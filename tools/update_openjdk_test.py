#!/usr/bin/env python3
# Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
# for details. All rights reserved. Use of this source code is governed by a
# BSD-style license that can be found in the LICENSE file.
"""Unit tests for tools/update_openjdk.py."""

import contextlib
import hashlib
import http.client
import io
import json
import os
import shutil
import ssl
import stat
import subprocess
import sys
import tarfile
import tempfile
import unittest
from unittest import mock
import zipfile

TOOLS_DIR = os.path.dirname(os.path.abspath(__file__))
if TOOLS_DIR not in sys.path:
    sys.path.insert(0, TOOLS_DIR)

import update_openjdk


def to_bytes(payload):
    if isinstance(payload, str):
        return payload.encode('utf-8')
    return payload


def make_tar_gz(path, entries):
    """Creates a .tar.gz archive from a list of (name, kind, payload, mode)."""
    with tarfile.open(path, 'w:gz') as tar:
        for name, kind, payload, mode in entries:
            info = tarfile.TarInfo(name=name)
            info.mode = mode
            if kind == 'dir':
                info.type = tarfile.DIRTYPE
                tar.addfile(info)
            elif kind == 'file':
                data = to_bytes(payload)
                info.size = len(data)
                tar.addfile(info, io.BytesIO(data))
            elif kind == 'symlink':
                info.type = tarfile.SYMTYPE
                info.linkname = payload
                tar.addfile(info)
            else:
                raise ValueError(f'Unknown kind: {kind}')


def make_zip(path, entries):
    """Creates a .zip archive from a list of (name, payload, external_attr)."""
    with zipfile.ZipFile(path, 'w') as zf:
        for name, payload, external_attr in entries:
            info = zipfile.ZipInfo(name)
            if external_attr is not None:
                info.external_attr = external_attr
            zf.writestr(info, to_bytes(payload))


def sha256_file(path):
    h = hashlib.sha256()
    with open(path, 'rb') as f:
        h.update(f.read())
    return h.hexdigest()


class UpdateOpenJdkTest(unittest.TestCase):

    def test_jdk_specs(self):
        jdk8 = update_openjdk.get_jdk_spec(8)
        self.assertEqual(jdk8.folder, 'jdk8')
        self.assertTrue(jdk8.is_lts)
        self.assertEqual([p.name for p in jdk8.platforms],
                         ['linux-x86', 'darwin-x86'])
        self.assertEqual(jdk8.platforms[1].adoptium_arch, 'x64')
        self.assertTrue(jdk8.platforms[1].strip_macos_bundle)

        jdk21 = update_openjdk.get_jdk_spec(21)
        self.assertEqual(jdk21.folder, 'jdk-21')
        self.assertTrue(jdk21.is_lts)
        self.assertEqual([p.name for p in jdk21.platforms],
                         ['linux', 'osx', 'windows'])
        self.assertEqual(jdk21.platforms[1].adoptium_arch, 'aarch64')
        self.assertFalse(jdk21.platforms[1].strip_macos_bundle)

        jdk27 = update_openjdk.get_jdk_spec(27)
        self.assertEqual(jdk27.folder, 'jdk-27')
        self.assertFalse(jdk27.is_lts)

        with self.assertRaises(update_openjdk.UpdateError):
            update_openjdk.get_jdk_spec(9)

    def test_parse_jdk_versions(self):
        self.assertEqual(update_openjdk.parse_jdk_versions(None),
                         [8, 11, 17, 21, 25, 27])
        self.assertEqual(update_openjdk.parse_jdk_versions(['21, 25', '21']),
                         [21, 25])
        with self.assertRaises(update_openjdk.UpdateError):
            update_openjdk.parse_jdk_versions(['abc'])

    def test_ensure_https_url(self):
        update_openjdk.ensure_https_url('https://api.adoptium.net/v3/test')
        for bad in (
                'http://api.adoptium.net/v3/test',
                'file:///etc/passwd',
                'ftp://example.com/jdk.tar.gz',
                'https:///no-host',
        ):
            with self.assertRaises(update_openjdk.UpdateError):
                update_openjdk.ensure_https_url(bad)

    def test_select_release_skips_incomplete(self):
        spec = update_openjdk.get_jdk_spec(27)
        valid_sha = 'a' * 64

        def make_binary(os_name, arch, filename, project='jdk'):
            return {
                'architecture': arch,
                'heap_size': 'normal',
                'image_type': 'jdk',
                'jvm_impl': 'hotspot',
                'os': os_name,
                'project': project,
                'scm_ref': 'jdk-27.0.1.1+4_adopt',
                'package': {
                    'checksum': valid_sha,
                    'checksum_link': f'https://example.com/{filename}.sha256',
                    'link': f'https://example.com/{filename}',
                    'name': filename,
                    'signature_link': f'https://example.com/{filename}.sig',
                    'size': 123,
                },
            }

        payload = [
            {
                'release_name':
                    'jdk-27.0.2+1',
                'release_type':
                    'ga',
                'release_link':
                    'https://github.com/adoptium/temurin27-binaries/releases/tag/jdk-27.0.2%2B1',
                'timestamp':
                    '2026-12-01T00:00:00Z',
                'version_data': {
                    'major': 27,
                    'openjdk_version': '27.0.2+1',
                },
                'binaries': [make_binary('linux', 'x64', 'linux.tar.gz')],
            },
            {
                'release_name':
                    'jdk-27.0.1.1+4',
                'release_type':
                    'ga',
                'release_link':
                    'https://github.com/adoptium/temurin27-binaries/releases/tag/jdk-27.0.1.1%2B4',
                'timestamp':
                    '2026-11-18T10:08:11Z',
                'version_data': {
                    'major': 27,
                    'openjdk_version': '27.0.1.1+4',
                },
                'binaries': [
                    make_binary('linux', 'x64', 'valhalla.tar.gz', 'valhalla'),
                    {
                        'architecture': 'x64',
                        'heap_size': 'normal',
                        'image_type': 'jdk',
                        'jvm_impl': 'hotspot',
                        'os': 'linux',
                        'project': 'jdk',
                        'package': {
                            'checksum': valid_sha,
                            'link': 'https://example.com/incomplete.tar.gz',
                            'name': 'incomplete.tar.gz',
                            'signature_link': '',
                        },
                    },
                    make_binary('linux', 'x64', 'linux.tar.gz'),
                    make_binary('mac', 'aarch64', 'mac.tar.gz'),
                    make_binary('windows', 'x64', 'win.zip'),
                ],
            },
        ]
        selected = update_openjdk.select_release_from_payload(spec, payload)
        self.assertEqual(selected.release_name, 'jdk-27.0.1.1+4')
        self.assertEqual(selected.packages['linux'].name, 'linux.tar.gz')

        with self.assertRaises(update_openjdk.UpdateError):
            update_openjdk.select_release_from_payload(
                spec, payload, release_name='jdk-27.0.2+1')

        # Mismatched major version must be rejected for --release-name.
        jdk21 = update_openjdk.get_jdk_spec(21)
        with self.assertRaises(update_openjdk.UpdateError):
            update_openjdk.select_release_from_payload(
                jdk21, payload, release_name='jdk-27.0.1.1+4')

        # Non-GA release_type (e.g., EA) must be rejected.
        ea_release = dict(payload[1], release_type='ea')
        with self.assertRaises(update_openjdk.UpdateError):
            update_openjdk.select_release_from_payload(
                spec, [ea_release], release_name='jdk-27.0.1.1+4')
        with self.assertRaises(update_openjdk.UpdateError):
            update_openjdk.select_release_from_payload(spec, [ea_release])

    def test_retryable_network_errors_in_fetch_and_download(self):
        errors = [
            http.client.RemoteDisconnected('remote closed'),
            ConnectionResetError('reset by peer'),
            ssl.SSLError('EOF occurred in violation of protocol'),
        ]
        for err in errors:
            with contextlib.ExitStack() as stack:
                stack.enter_context(
                    mock.patch.object(update_openjdk.HTTPS_OPENER,
                                      'open',
                                      side_effect=err))
                stack.enter_context(
                    mock.patch.object(update_openjdk.time, 'sleep'))
                with self.assertRaises(update_openjdk.UpdateError):
                    update_openjdk.fetch_bytes('https://example.com/data')
                with tempfile.TemporaryDirectory() as tmp:
                    dest = os.path.join(tmp, 'file.bin')
                    with self.assertRaises(update_openjdk.UpdateError):
                        update_openjdk.download_file(
                            'https://example.com/file.bin', dest)
                    self.assertFalse(os.path.exists(dest))

        # Mid-stream ConnectionResetError during copyfileobj retries and
        # succeeds on the next attempt.
        class FlakyResponse:

            def __init__(self, fail_read):
                self._fail_read = fail_read
                self._done = False

            def read(self, _size=-1):
                if self._fail_read:
                    raise ConnectionResetError('mid-stream reset')
                if self._done:
                    return b''
                self._done = True
                return b'complete-archive-bytes'

            def __enter__(self):
                return self

            def __exit__(self, *_args):
                return False

        with tempfile.TemporaryDirectory() as tmp:
            dest = os.path.join(tmp, 'jdk.tar.gz')
            with contextlib.ExitStack() as stack:
                stack.enter_context(
                    mock.patch.object(
                        update_openjdk.HTTPS_OPENER,
                        'open',
                        side_effect=[FlakyResponse(True),
                                     FlakyResponse(False)]))
                stack.enter_context(
                    mock.patch.object(update_openjdk.time, 'sleep'))
                update_openjdk.download_file('https://example.com/jdk.tar.gz',
                                             dest)
            with open(dest, 'rb') as f:
                self.assertEqual(f.read(), b'complete-archive-bytes')

    def test_unsafe_package_name_rejected(self):
        spec = update_openjdk.get_jdk_spec(27)
        bad_binary = {
            'architecture': 'x64',
            'heap_size': 'normal',
            'image_type': 'jdk',
            'jvm_impl': 'hotspot',
            'os': 'linux',
            'project': 'jdk',
            'package': {
                'checksum': 'a' * 64,
                'link': 'https://example.com/x.tar.gz',
                'name': '../escape.tar.gz',
                'signature_link': 'https://example.com/x.tar.gz.sig',
            },
        }
        with self.assertRaises(update_openjdk.UpdateError):
            update_openjdk.find_platform_package([bad_binary],
                                                 spec.platforms[0])

    def test_verify_sha256_and_checksum_file(self):
        spec = update_openjdk.get_jdk_spec(27)
        with tempfile.TemporaryDirectory() as tmp:
            archive = os.path.join(tmp, 'jdk.tar.gz')
            with open(archive, 'wb') as f:
                f.write(b'hello temurin')
            digest = sha256_file(archive)
            pkg = update_openjdk.PackageInfo(
                platform=spec.platforms[0],
                name='jdk.tar.gz',
                link='https://example.com/jdk.tar.gz',
                checksum=digest,
                checksum_link='https://example.com/jdk.tar.gz.sha256.txt',
                signature_link='https://example.com/jdk.tar.gz.sig',
                size=len(b'hello temurin'),
                scm_ref='ref',
            )
            self.assertEqual(
                update_openjdk.verify_sha256(archive, pkg,
                                             f'{digest}  jdk.tar.gz\n'), digest)
            self.assertEqual(
                update_openjdk.verify_sha256(archive, pkg,
                                             f'{digest} *./jdk.tar.gz\n'),
                digest)

            with self.assertRaises(update_openjdk.UpdateError):
                update_openjdk.verify_sha256(archive, pkg,
                                             f'{"0" * 64}  jdk.tar.gz\n')

            with self.assertRaises(update_openjdk.UpdateError):
                update_openjdk.verify_sha256(archive, pkg,
                                             f'{digest}  other.tar.gz\n')

            wrong_size_pkg = update_openjdk.PackageInfo(
                platform=pkg.platform,
                name=pkg.name,
                link=pkg.link,
                checksum=digest,
                checksum_link=pkg.checksum_link,
                signature_link=pkg.signature_link,
                size=999,
                scm_ref='ref',
            )
            with self.assertRaises(update_openjdk.UpdateError):
                update_openjdk.verify_sha256(archive, wrong_size_pkg)

            with open(archive, 'wb') as f:
                f.write(b'tampered data')
            with self.assertRaises(update_openjdk.UpdateError):
                update_openjdk.verify_sha256(archive, pkg)

    def test_embedded_adoptium_gpg_key_fingerprint(self):
        if not shutil.which('gpg'):
            self.skipTest('gpg not installed')
        with tempfile.TemporaryDirectory() as tmp:
            gpg_bin, gnupghome = update_openjdk.create_isolated_gpg_homedir(tmp)
            self.assertTrue(os.path.isdir(gnupghome))
            self.assertTrue(os.path.isfile(gpg_bin))

    def test_gpg_signature_verification_end_to_end(self):
        gpg_bin = shutil.which('gpg')
        if not gpg_bin:
            self.skipTest('gpg not installed')
        with tempfile.TemporaryDirectory() as tmp:
            signer_home = os.path.join(tmp, 'signer')
            os.makedirs(signer_home, mode=0o700)
            batch_params = ('%no-protection\n'
                            'Key-Type: RSA\n'
                            'Key-Length: 2048\n'
                            'Name-Real: Test Signer\n'
                            'Name-Email: test@example.com\n'
                            'Expire-Date: 0\n'
                            '%commit\n')
            subprocess.run(
                [gpg_bin, '--homedir', signer_home, '--batch', '--gen-key'],
                input=batch_params.encode('utf-8'),
                stdout=subprocess.PIPE,
                stderr=subprocess.PIPE,
                check=True,
            )
            list_out = subprocess.check_output([
                gpg_bin, '--homedir', signer_home, '--batch', '--list-keys',
                '--with-colons', '--with-fingerprint'
            ]).decode('utf-8')
            fpr = update_openjdk.parse_primary_fingerprints(list_out)[0]
            pub_armor = subprocess.check_output([
                gpg_bin, '--homedir', signer_home, '--batch', '--armor',
                '--export', fpr
            ]).decode('utf-8')

            payload = os.path.join(tmp, 'archive.tar.gz')
            sig = payload + '.sig'
            with open(payload, 'wb') as f:
                f.write(b'authentic payload')
            subprocess.run(
                [
                    gpg_bin, '--homedir', signer_home, '--batch',
                    '--detach-sign', '--output', sig, payload
                ],
                stdout=subprocess.PIPE,
                stderr=subprocess.PIPE,
                check=True,
            )

            verify_parent = os.path.join(tmp, 'verify')
            os.makedirs(verify_parent)
            v_gpg, v_home = update_openjdk.create_isolated_gpg_homedir(
                verify_parent,
                public_key_armor=pub_armor,
                expected_fingerprint=fpr,
            )
            update_openjdk.verify_gpg_signature(v_gpg,
                                                v_home,
                                                sig,
                                                payload,
                                                expected_fingerprint=fpr)

            # Wrong pinned fingerprint must fail.
            with self.assertRaises(update_openjdk.UpdateError):
                update_openjdk.verify_gpg_signature(
                    v_gpg,
                    v_home,
                    sig,
                    payload,
                    expected_fingerprint=update_openjdk.
                    ADOPTIUM_GPG_FINGERPRINT,
                )

            # Signature checked against the real Adoptium key must fail.
            adoptium_parent = os.path.join(tmp, 'adoptium_verify')
            os.makedirs(adoptium_parent)
            a_gpg, a_home = update_openjdk.create_isolated_gpg_homedir(
                adoptium_parent)
            with self.assertRaises(update_openjdk.UpdateError):
                update_openjdk.verify_gpg_signature(a_gpg, a_home, sig, payload)

            # Tampered archive must fail.
            with open(payload, 'wb') as f:
                f.write(b'tampered! payload')
            with self.assertRaises(update_openjdk.UpdateError):
                update_openjdk.verify_gpg_signature(v_gpg,
                                                    v_home,
                                                    sig,
                                                    payload,
                                                    expected_fingerprint=fpr)

    def test_parse_gpg_verify_status_rejects_expired_or_wrong_key(self):
        fpr = update_openjdk.ADOPTIUM_GPG_FINGERPRINT
        good = (f'[GNUPG:] GOODSIG 843C48A565F8F04B Adoptium\n'
                f'[GNUPG:] VALIDSIG {fpr} 2026-11-18 1794996491 0 4 0 1 8 00 '
                f'{fpr}\n')
        update_openjdk.parse_gpg_verify_status(good, fpr)

        # Subkey signing bound to pinned primary key succeeds.
        subkey_fpr = '1' * 40
        good_subkey = (f'[GNUPG:] GOODSIG 1111111111111111 Adoptium\n'
                       f'[GNUPG:] VALIDSIG {subkey_fpr} 2026-11-18 1794996491 '
                       f'0 4 0 1 8 00 {fpr}\n')
        update_openjdk.parse_gpg_verify_status(good_subkey, fpr)

        # Revoked/expired key must fail even if VALIDSIG is present.
        with self.assertRaises(update_openjdk.UpdateError):
            update_openjdk.parse_gpg_verify_status(
                '[GNUPG:] EXPKEYSIG 843C48A565F8F04B Adoptium\n' + good, fpr)

    def test_safe_extract_tar_and_macos_layout(self):
        with tempfile.TemporaryDirectory() as tmp:
            # JDK 8 macOS bundle gets Contents/Home stripped.
            tar_path = os.path.join(tmp, 'jdk8_mac.tar.gz')
            make_tar_gz(tar_path, [
                ('jdk8u514-b01', 'dir', '', 0o755),
                ('jdk8u514-b01/Contents', 'dir', '', 0o755),
                ('jdk8u514-b01/Contents/Home', 'dir', '', 0o755),
                ('jdk8u514-b01/Contents/Home/bin', 'dir', '', 0o755),
                ('jdk8u514-b01/Contents/Home/bin/java', 'file', '#!/bin/sh\n',
                 0o755),
                ('jdk8u514-b01/Contents/Home/legal', 'dir', '', 0o755),
                ('jdk8u514-b01/Contents/Home/legal/LICENSE', 'file', 'GPL',
                 0o644),
                ('jdk8u514-b01/Contents/Home/legal/LINK', 'symlink', 'LICENSE',
                 0o777),
            ])
            top = update_openjdk.safe_extract_archive(
                tar_path, os.path.join(tmp, 'extract8'))
            jdk8_mac = update_openjdk.get_jdk_spec(8).platforms[1]
            src_dir = update_openjdk.resolve_jdk_source_dir(top, jdk8_mac)
            self.assertTrue(src_dir.endswith(os.path.join('Contents', 'Home')))
            java_mode = os.stat(os.path.join(src_dir, 'bin', 'java')).st_mode
            self.assertTrue(bool(java_mode & stat.S_IXUSR))

            # JDK 21 macOS bundle keeps Contents/Home.
            jdk21_mac = update_openjdk.get_jdk_spec(21).platforms[1]
            src_dir_21 = update_openjdk.resolve_jdk_source_dir(top, jdk21_mac)
            self.assertEqual(src_dir_21, top)

    def test_safe_extract_rejects_traversal_and_escaping_symlinks(self):
        with tempfile.TemporaryDirectory() as tmp:
            traversal_tar = os.path.join(tmp, 'traversal.tar.gz')
            make_tar_gz(traversal_tar, [
                ('../evil.txt', 'file', 'bad', 0o644),
            ])
            with self.assertRaises(update_openjdk.UpdateError):
                update_openjdk.safe_extract_archive(traversal_tar,
                                                    os.path.join(tmp, 'out1'))

            symlink_tar = os.path.join(tmp, 'symlink.tar.gz')
            make_tar_gz(symlink_tar, [
                ('jdk', 'dir', '', 0o755),
                ('jdk/escape', 'symlink', '../../etc/passwd', 0o777),
            ])
            with self.assertRaises(update_openjdk.UpdateError):
                update_openjdk.safe_extract_archive(symlink_tar,
                                                    os.path.join(tmp, 'out2'))

            traversal_zip = os.path.join(tmp, 'traversal.zip')
            make_zip(traversal_zip, [('../evil.txt', 'bad', None)])
            with self.assertRaises(update_openjdk.UpdateError):
                update_openjdk.safe_extract_archive(traversal_zip,
                                                    os.path.join(tmp, 'out3'))

            symlink_zip = os.path.join(tmp, 'symlink.zip')
            make_zip(symlink_zip, [('jdk/link', '/etc/passwd',
                                    (stat.S_IFLNK | 0o777) << 16)])
            with self.assertRaises(update_openjdk.UpdateError):
                update_openjdk.safe_extract_archive(symlink_zip,
                                                    os.path.join(tmp, 'out4'))

            # Symlink targeting extract_root plus chained traversal through a
            # symlinked directory must be rejected on both Python >= 3.12 and
            # Python < 3.12.
            chained_tar = os.path.join(tmp, 'chained.tar.gz')
            make_tar_gz(chained_tar, [
                ('jdk', 'dir', '', 0o755),
                ('jdk/sub', 'symlink', '..', 0o777),
                ('jdk/sub/out', 'symlink', '..', 0o777),
                ('jdk/sub/out/escaped.txt', 'file', 'bad', 0o644),
            ])
            for py_ver in (sys.version_info, (3, 11, 0)):
                out_dir = os.path.join(tmp, f'out_chained_{py_ver[1]}')
                with mock.patch.object(update_openjdk.sys, 'version_info',
                                       py_ver):
                    with self.assertRaises(update_openjdk.UpdateError):
                        update_openjdk.safe_extract_archive(
                            chained_tar, out_dir)
                self.assertFalse(
                    os.path.exists(os.path.join(tmp, 'escaped.txt')))

            # Symlink targeting through another symlinked directory must fail.
            nested_symlink_tar = os.path.join(tmp, 'nested_symlink.tar.gz')
            make_tar_gz(nested_symlink_tar, [
                ('jdk', 'dir', '', 0o755),
                ('jdk/a', 'dir', '', 0o755),
                ('jdk/a/b', 'dir', '', 0o755),
                ('jdk/a/link1', 'symlink', '..', 0o777),
                ('jdk/a/b/link2', 'symlink', '../link1/..', 0o777),
            ])
            with self.assertRaises(update_openjdk.UpdateError):
                update_openjdk.safe_extract_archive(nested_symlink_tar,
                                                    os.path.join(tmp, 'out5'))

            # Dangling internal symlink must fail validation before copytree.
            dangling_tar = os.path.join(tmp, 'dangling.tar.gz')
            make_tar_gz(dangling_tar, [
                ('jdk', 'dir', '', 0o755),
                ('jdk/broken', 'symlink', 'nonexistent', 0o777),
            ])
            with self.assertRaises(update_openjdk.UpdateError):
                update_openjdk.safe_extract_archive(dangling_tar,
                                                    os.path.join(tmp, 'out6'))

            # Corrupt tar/zip archives must raise UpdateError.
            corrupt_tar = os.path.join(tmp, 'corrupt.tar.gz')
            with open(corrupt_tar, 'wb') as f:
                f.write(b'not a valid tar.gz')
            with self.assertRaises(update_openjdk.UpdateError):
                update_openjdk.safe_extract_archive(corrupt_tar,
                                                    os.path.join(tmp, 'out7'))

            corrupt_zip = os.path.join(tmp, 'corrupt.zip')
            with open(corrupt_zip, 'wb') as f:
                f.write(b'not a valid zip')
            with self.assertRaises(update_openjdk.UpdateError):
                update_openjdk.safe_extract_archive(corrupt_zip,
                                                    os.path.join(tmp, 'out8'))

    def test_installed_version_tracking_and_staleness(self):
        spec = update_openjdk.get_jdk_spec(21)
        with tempfile.TemporaryDirectory() as tmp:
            jdk_dir = os.path.join(tmp, 'jdk-21')
            os.makedirs(jdk_dir)
            for p, h in (('linux', '111'), ('osx', '222'), ('windows', '333')):
                with open(os.path.join(jdk_dir, f'{p}.tar.gz.sha1'), 'w') as f:
                    f.write(h)

            metadata = {
                'jdk-21': {
                    'feature_version': 21,
                    'vendor': 'Eclipse Adoptium',
                    'release_name': 'jdk-21.0.13.1+2',
                    'platforms': {
                        'linux': {
                            'gcs_sha1': '111'
                        },
                        'osx': {
                            'gcs_sha1': '222'
                        },
                        'windows': {
                            'gcs_sha1': '333'
                        },
                    },
                }
            }
            info = update_openjdk.get_installed_jdk_info(spec,
                                                         metadata,
                                                         openjdk_dir=tmp,
                                                         download_current=False)
            self.assertEqual(info.source, 'temurin_versions.json')
            self.assertEqual(info.release_name, 'jdk-21.0.13.1+2')
            self.assertTrue(info.all_platforms_verified)

            target_same = update_openjdk.ReleaseInfo(
                feature_version=21,
                release_name='jdk-21.0.13.1+2',
                openjdk_version='21.0.13.1+2-LTS',
                release_link='https://example.com',
                timestamp='2026-11-18T15:41:19Z',
                scm_ref='ref',
                packages={},
            )
            self.assertFalse(update_openjdk.is_update_needed(info, target_same))

            # Modify one .sha1 file -> metadata becomes stale. Without fresh
            # .tar.gz/.success markers and with download_current=False, an
            # outdated local linux/ directory must NOT be parsed as current.
            sha1_path = os.path.join(jdk_dir, 'linux.tar.gz.sha1')
            with open(sha1_path, 'w') as f:
                f.write('999')
            linux_dir = os.path.join(jdk_dir, 'linux')
            os.makedirs(linux_dir)
            with open(os.path.join(linux_dir, 'release'), 'w') as f:
                f.write('IMPLEMENTOR="Oracle Corporation"\n'
                        'JAVA_RUNTIME_VERSION="21.0.1+12-29"\n')
            with mock.patch.object(update_openjdk.defines,
                                   'is_linux',
                                   return_value=True):
                outdated_local = update_openjdk.get_installed_jdk_info(
                    spec, metadata, openjdk_dir=tmp, download_current=False)
            self.assertEqual(outdated_local.version_display,
                             'unknown (outdated local extraction)')
            self.assertTrue(
                update_openjdk.is_update_needed(outdated_local, target_same))

            # Empty or mismatched .success files must still be treated as
            # outdated even if their mtime is newer than the .sha1 file.
            tar_gz_path = os.path.join(jdk_dir, 'linux.tar.gz')
            success_path = os.path.join(jdk_dir, 'linux.success')
            with open(tar_gz_path, 'wb') as f:
                f.write(b'')
            sha1_mtime = os.path.getmtime(sha1_path)
            for stale_marker in ('', '000'):
                with open(success_path, 'w') as f:
                    f.write(stale_marker)
                os.utime(success_path, (sha1_mtime + 1, sha1_mtime + 1))
                with mock.patch.object(update_openjdk.defines,
                                       'is_linux',
                                       return_value=True):
                    poisoned = update_openjdk.get_installed_jdk_info(
                        spec, metadata, openjdk_dir=tmp, download_current=False)
                self.assertEqual(poisoned.version_display,
                                 'unknown (outdated local extraction)')

            # Mark the local extraction fresh with matching SHA1 in .success ->
            # falls back to reading its release file.
            with open(success_path, 'w') as f:
                f.write('999')

            with mock.patch.object(update_openjdk.defines,
                                   'is_linux',
                                   return_value=True):
                stale_info = update_openjdk.get_installed_jdk_info(
                    spec, metadata, openjdk_dir=tmp, download_current=False)
            self.assertEqual(stale_info.vendor, 'Oracle Corporation')
            self.assertTrue(
                update_openjdk.is_update_needed(stale_info, target_same))

            # Even if the host platform matches target_same, disagreement in
            # temurin_versions.json on a non-host platform must still require an
            # update (never falsely report UP TO DATE).
            with open(os.path.join(linux_dir, 'release'), 'w') as f:
                f.write('IMPLEMENTOR="Eclipse Adoptium"\n'
                        'JAVA_RUNTIME_VERSION="21.0.13.1+2-LTS"\n')
            with open(os.path.join(linux_dir, 'README.google'), 'w') as f:
                f.write('Version: jdk-21.0.13.1+2\n')
            with mock.patch.object(update_openjdk.defines,
                                   'is_linux',
                                   return_value=True):
                partial_info = update_openjdk.get_installed_jdk_info(
                    spec, metadata, openjdk_dir=tmp, download_current=False)
            self.assertFalse(partial_info.all_platforms_verified)
            self.assertIn('temurin_versions.json out of sync',
                          partial_info.version_display)
            self.assertTrue(
                update_openjdk.is_update_needed(partial_info, target_same))

    def test_check_never_downloads_current(self):
        fake_installed = update_openjdk.InstalledJdkInfo(
            vendor='unknown',
            release_name='',
            version_display='unknown (not downloaded locally)',
            source='filesystem',
            complete_sha1s=True,
            all_platforms_verified=False,
        )
        fake_target = update_openjdk.ReleaseInfo(
            feature_version=21,
            release_name='jdk-21.0.13.1+2',
            openjdk_version='21.0.13.1+2-LTS',
            release_link='https://example.com',
            timestamp='2026-11-18T15:41:19Z',
            scm_ref='ref',
            packages={},
        )
        with contextlib.ExitStack() as stack:
            stack.enter_context(
                mock.patch.object(update_openjdk,
                                  'load_versions_metadata',
                                  return_value={}))
            mock_installed = stack.enter_context(
                mock.patch.object(update_openjdk,
                                  'get_installed_jdk_info',
                                  return_value=fake_installed))
            stack.enter_context(
                mock.patch.object(update_openjdk,
                                  'fetch_target_release',
                                  return_value=fake_target))
            rc = update_openjdk.main(['--check', '--jdk-version', '21'])
        self.assertEqual(rc, 0)
        mock_installed.assert_called_once()
        self.assertFalse(mock_installed.call_args.kwargs['download_current'])

    def test_load_versions_metadata_invalid_json_and_run_command_error(self):
        with tempfile.TemporaryDirectory() as tmp:
            bad_json = os.path.join(tmp, 'temurin_versions.json')
            with open(bad_json, 'w') as f:
                f.write('{invalid json')
            with self.assertRaises(update_openjdk.UpdateError):
                update_openjdk.load_versions_metadata(bad_json)

        with mock.patch.object(update_openjdk.subprocess,
                               'check_call',
                               side_effect=subprocess.CalledProcessError(
                                   2, ['false'])):
            with self.assertRaises(update_openjdk.UpdateError):
                update_openjdk.run_command(['false'])

    def test_update_jdk_end_to_end_mocked_upload(self):
        spec = update_openjdk.get_jdk_spec(8)
        with tempfile.TemporaryDirectory() as tmp:
            openjdk_dir = os.path.join(tmp, 'openjdk')
            jdk8_dir = os.path.join(openjdk_dir, 'jdk8')
            os.makedirs(jdk8_dir)
            versions_file = os.path.join(openjdk_dir, 'temurin_versions.json')

            src_archives = os.path.join(tmp, 'remote')
            os.makedirs(src_archives)
            linux_tar = os.path.join(src_archives, 'linux.tar.gz')
            mac_tar = os.path.join(src_archives, 'mac.tar.gz')
            make_tar_gz(linux_tar, [
                ('jdk8u514-b01', 'dir', '', 0o755),
                ('jdk8u514-b01/bin', 'dir', '', 0o755),
                ('jdk8u514-b01/bin/java', 'file', 'linux-java', 0o755),
                ('jdk8u514-b01/LICENSE', 'file', 'GPL', 0o644),
                ('jdk8u514-b01/LICENSE_LINK', 'symlink', 'LICENSE', 0o777),
            ])
            make_tar_gz(mac_tar, [
                ('jdk8u514-b01', 'dir', '', 0o755),
                ('jdk8u514-b01/Contents', 'dir', '', 0o755),
                ('jdk8u514-b01/Contents/Home', 'dir', '', 0o755),
                ('jdk8u514-b01/Contents/Home/bin', 'dir', '', 0o755),
                ('jdk8u514-b01/Contents/Home/bin/java', 'file', 'mac-java',
                 0o755),
            ])

            linux_sha = sha256_file(linux_tar)
            mac_sha = sha256_file(mac_tar)
            release = update_openjdk.ReleaseInfo(
                feature_version=8,
                release_name='jdk8u514-b01',
                openjdk_version='1.8.0_514-b01',
                release_link=
                'https://github.com/adoptium/temurin8-binaries/releases/tag/jdk8u514-b01',
                timestamp='2026-11-19T20:41:10Z',
                scm_ref='jdk8u514-b01_adopt',
                packages={
                    'linux-x86':
                        update_openjdk.PackageInfo(
                            platform=spec.platforms[0],
                            name='linux.tar.gz',
                            link='https://example.com/linux.tar.gz',
                            checksum=linux_sha,
                            checksum_link='https://example.com/linux.sha256',
                            signature_link='https://example.com/linux.sig',
                            size=os.path.getsize(linux_tar),
                            scm_ref='jdk8u514-b01_adopt',
                        ),
                    'darwin-x86':
                        update_openjdk.PackageInfo(
                            platform=spec.platforms[1],
                            name='mac.tar.gz',
                            link='https://example.com/mac.tar.gz',
                            checksum=mac_sha,
                            checksum_link='https://example.com/mac.sha256',
                            signature_link='https://example.com/mac.sig',
                            size=os.path.getsize(mac_tar),
                            scm_ref='jdk8u514-b01_adopt',
                        ),
                },
            )

            def fake_download(url, dest, timeout=120):
                if url.endswith('linux.tar.gz'):
                    shutil.copyfile(linux_tar, dest)
                elif url.endswith('mac.tar.gz'):
                    shutil.copyfile(mac_tar, dest)
                else:
                    with open(dest, 'wb') as f:
                        f.write(b'fake-sig')

            def fake_fetch_bytes(url, timeout=30, accept=None):
                if url.endswith('linux.sha256'):
                    return f'{linux_sha}  linux.tar.gz\n'.encode('utf-8')
                return f'{mac_sha}  mac.tar.gz\n'.encode('utf-8')

            inspected = {}
            git_commands = []

            def fake_run_command(cmd, cwd=None):
                if cmd[0] == 'upload_to_google_storage.py':
                    plat = cmd[-1]
                    plat_dir = os.path.join(cwd, plat)
                    inspected[plat] = {
                        'has_java':
                            os.path.isfile(os.path.join(plat_dir, 'bin',
                                                        'java')),
                        'has_readme':
                            os.path.isfile(
                                os.path.join(plat_dir, 'README.google')),
                        'link_is_symlink':
                            os.path.islink(
                                os.path.join(plat_dir, 'LICENSE_LINK')),
                    }
                    with open(os.path.join(cwd, f'{plat}.tar.gz'), 'wb') as f:
                        f.write(b'tarball')
                    with open(os.path.join(cwd, f'{plat}.tar.gz.sha1'),
                              'w') as f:
                        f.write(f'sha1-{plat}')
                elif cmd[0] == 'git':
                    git_commands.append(cmd)

            metadata = {}
            with contextlib.ExitStack() as stack:
                stack.enter_context(
                    mock.patch.object(update_openjdk,
                                      'create_isolated_gpg_homedir',
                                      return_value=('/usr/bin/gpg', tmp)))
                stack.enter_context(
                    mock.patch.object(update_openjdk,
                                      'download_file',
                                      side_effect=fake_download))
                stack.enter_context(
                    mock.patch.object(update_openjdk,
                                      'fetch_bytes',
                                      side_effect=fake_fetch_bytes))
                stack.enter_context(
                    mock.patch.object(update_openjdk, 'verify_gpg_signature'))
                stack.enter_context(
                    mock.patch.object(update_openjdk.utils, 'stop_gradle'))
                stack.enter_context(
                    mock.patch.object(update_openjdk,
                                      'run_command',
                                      side_effect=fake_run_command))
                update_openjdk.update_jdk(
                    spec,
                    release,
                    metadata,
                    upload=True,
                    git_add=True,
                    openjdk_dir=openjdk_dir,
                    versions_file=versions_file,
                )

            self.assertTrue(inspected['linux-x86']['has_java'])
            self.assertTrue(inspected['linux-x86']['has_readme'])
            self.assertFalse(inspected['linux-x86']['link_is_symlink'])
            self.assertTrue(inspected['darwin-x86']['has_java'])
            self.assertTrue(inspected['darwin-x86']['has_readme'])

            # Cleaned up extracted directories and tarballs after upload.
            self.assertFalse(os.path.exists(os.path.join(jdk8_dir,
                                                         'linux-x86')))
            self.assertFalse(
                os.path.exists(os.path.join(jdk8_dir, 'linux-x86.tar.gz')))

            with open(versions_file, 'r') as f:
                saved = json.load(f)
            self.assertEqual(saved['jdk8']['release_name'], 'jdk8u514-b01')
            self.assertEqual(
                saved['jdk8']['platforms']['linux-x86']['gcs_sha1'],
                'sha1-linux-x86')
            self.assertEqual(
                saved['jdk8']['platforms']['darwin-x86']['gcs_sha1'],
                'sha1-darwin-x86')
            self.assertEqual(len(git_commands), 1)
            self.assertEqual(git_commands[0][:2], ['git', 'add'])

    def test_upload_failure_unlinks_sha1(self):
        spec = update_openjdk.get_jdk_spec(8)
        with tempfile.TemporaryDirectory() as tmp:
            openjdk_dir = os.path.join(tmp, 'openjdk')
            jdk8_dir = os.path.join(openjdk_dir, 'jdk8')
            os.makedirs(jdk8_dir)
            versions_file = os.path.join(openjdk_dir, 'temurin_versions.json')

            src_archives = os.path.join(tmp, 'remote')
            os.makedirs(src_archives)
            linux_tar = os.path.join(src_archives, 'linux.tar.gz')
            mac_tar = os.path.join(src_archives, 'mac.tar.gz')
            make_tar_gz(linux_tar, [
                ('jdk8u514-b01', 'dir', '', 0o755),
                ('jdk8u514-b01/bin', 'dir', '', 0o755),
                ('jdk8u514-b01/bin/java', 'file', 'linux-java', 0o755),
            ])
            make_tar_gz(mac_tar, [
                ('jdk8u514-b01', 'dir', '', 0o755),
                ('jdk8u514-b01/Contents', 'dir', '', 0o755),
                ('jdk8u514-b01/Contents/Home', 'dir', '', 0o755),
                ('jdk8u514-b01/Contents/Home/bin', 'dir', '', 0o755),
                ('jdk8u514-b01/Contents/Home/bin/java', 'file', 'mac-java',
                 0o755),
            ])
            linux_sha = sha256_file(linux_tar)
            mac_sha = sha256_file(mac_tar)
            release = update_openjdk.ReleaseInfo(
                feature_version=8,
                release_name='jdk8u514-b01',
                openjdk_version='1.8.0_514-b01',
                release_link='https://example.com/tag',
                timestamp='2026-11-19T20:41:10Z',
                scm_ref='jdk8u514-b01_adopt',
                packages={
                    'linux-x86':
                        update_openjdk.PackageInfo(
                            platform=spec.platforms[0],
                            name='linux.tar.gz',
                            link='https://example.com/linux.tar.gz',
                            checksum=linux_sha,
                            checksum_link='',
                            signature_link='https://example.com/linux.sig',
                            size=os.path.getsize(linux_tar),
                            scm_ref='jdk8u514-b01_adopt',
                        ),
                    'darwin-x86':
                        update_openjdk.PackageInfo(
                            platform=spec.platforms[1],
                            name='mac.tar.gz',
                            link='https://example.com/mac.tar.gz',
                            checksum=mac_sha,
                            checksum_link='',
                            signature_link='https://example.com/mac.sig',
                            size=os.path.getsize(mac_tar),
                            scm_ref='jdk8u514-b01_adopt',
                        ),
                },
            )

            def fake_download(url, dest, timeout=120):
                if url.endswith('linux.tar.gz'):
                    shutil.copyfile(linux_tar, dest)
                elif url.endswith('mac.tar.gz'):
                    shutil.copyfile(mac_tar, dest)
                else:
                    with open(dest, 'wb') as f:
                        f.write(b'fake-sig')

            def failing_upload(cmd, cwd=None):
                plat = cmd[-1]
                sha1_path = os.path.join(cwd, f'{plat}.tar.gz.sha1')
                with open(sha1_path, 'w') as f:
                    f.write(f'sha1-{plat}')
                if plat == 'darwin-x86':
                    raise subprocess.CalledProcessError(1, cmd)

            with contextlib.ExitStack() as stack:
                stack.enter_context(
                    mock.patch.object(update_openjdk,
                                      'create_isolated_gpg_homedir',
                                      return_value=('/usr/bin/gpg', tmp)))
                stack.enter_context(
                    mock.patch.object(update_openjdk,
                                      'download_file',
                                      side_effect=fake_download))
                stack.enter_context(
                    mock.patch.object(update_openjdk, 'verify_gpg_signature'))
                stack.enter_context(
                    mock.patch.object(update_openjdk.utils, 'stop_gradle'))
                stack.enter_context(
                    mock.patch.object(update_openjdk,
                                      'run_command',
                                      side_effect=failing_upload))
                with self.assertRaises(subprocess.CalledProcessError):
                    update_openjdk.update_jdk(
                        spec,
                        release,
                        {},
                        upload=True,
                        git_add=False,
                        openjdk_dir=openjdk_dir,
                        versions_file=versions_file,
                    )

            self.assertTrue(
                os.path.exists(os.path.join(jdk8_dir, 'linux-x86.tar.gz.sha1')))
            self.assertFalse(
                os.path.exists(os.path.join(jdk8_dir,
                                            'darwin-x86.tar.gz.sha1')))
            self.assertFalse(os.path.exists(versions_file))


if __name__ == '__main__':
    unittest.main()
