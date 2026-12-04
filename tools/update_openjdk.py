#!/usr/bin/env python3
# Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
# for details. All rights reserved. Use of this source code is governed by a
# BSD-style license that can be found in the LICENSE file.
"""Checks for and applies Eclipse Temurin OpenJDK updates in third_party/openjdk.

Manages the LTS releases (JDK 8, 11, 17, 21, 25) and latest non-LTS release
(JDK 27) using the Eclipse Adoptium API v3 (https://api.adoptium.net/v3).

For each outdated JDK version, this script:
1. Queries Adoptium for the latest GA release containing all required platforms.
2. Downloads each platform archive, its .sha256.txt file, and its detached GPG
   .sig signature over HTTPS into a temporary directory.
3. Validates archive size, SHA-256 checksum (against both the API metadata and
   .sha256.txt), and the GPG signature against the pinned Eclipse Adoptium GPG
   public key (3B04D753C9050D9A5D343F39843C48A565F8F04B) in an isolated keyring.
4. Safely extracts each archive, checks expected JDK layout (stripping
   Contents/Home for jdk8/darwin-x86), dereferences symlinks, and generates
   README.google.
5. Uploads each platform directory with upload_to_google_storage.py, cleans up
   temporary extracted directories/tarballs, updates
   third_party/openjdk/temurin_versions.json, and stages the updated files in
   git.
"""

import argparse
from dataclasses import dataclass
import hashlib
import hmac
import http.client
import json
import os
import re
import shutil
import ssl
import stat
import subprocess
import sys
import tarfile
import tempfile
import time
import urllib.error
import urllib.parse
import urllib.request
import zipfile

import defines
import utils

DEFAULT_JDK_VERSIONS = (8, 11, 17, 21, 25, 27)
LTS_JDK_VERSIONS = frozenset((8, 11, 17, 21, 25))

OPENJDK_DIR = os.path.join(utils.THIRD_PARTY, 'openjdk')
VERSIONS_FILE = os.path.join(OPENJDK_DIR, 'temurin_versions.json')

ADOPTIUM_API_BASE = 'https://api.adoptium.net/v3'
ADOPTIUM_RELEASES_PAGE = 'https://adoptium.net/temurin/releases/'
ADOPTIUM_VENDOR = 'Eclipse Adoptium'
USER_AGENT = 'r8-update-openjdk/1.0'

API_TIMEOUT_SECONDS = 30
DOWNLOAD_TIMEOUT_SECONDS = 120
DOWNLOAD_ATTEMPTS = 5
FEATURE_RELEASE_PAGE_SIZE = 5

# Official Eclipse Adoptium GPG signing key:
#   uid: Adoptium GPG Key (DEB/RPM Signing Key) <temurin-dev@eclipse.org>
#   source: https://packages.adoptium.net/artifactory/api/gpg/key/public
ADOPTIUM_GPG_FINGERPRINT = '3B04D753C9050D9A5D343F39843C48A565F8F04B'
ADOPTIUM_GPG_PUBLIC_KEY = """\
-----BEGIN PGP PUBLIC KEY BLOCK-----

mQENBGGTvTQBCAC6ey144n7CG8foafF6mwgIBN1fIm1ILZDuGS4tMr0/XI8pgJnT
QvsPxZWEvtSm7bEMObzEoZJcXwjBcJl1B0ui8k5kHMTI75gCmZPsoKLFWIEpuRBQ
PBocusw80apDmLnNDQLVQvDFtEua5gaNa/fRw9YsmBoXBqvgrjFUIdGyWoQvH5+a
9OYlWD9n5VV0gnVMb+aclwVzB/zJw3kHGSgzuMtlAHeQiah7Y8yomQn/UIX8yqDf
+11sP3+c87YcjkRqImRTtmKEDcEtGPAIXC6SYA+uEEkbYE0Fy0chkvtnVWJ597fa
Epai4rnICU8zoJ6X5z3v1aM2WerhX9oq9X8PABEBAAG0QEFkb3B0aXVtIEdQRyBL
ZXkgKERFQi9SUE0gU2lnbmluZyBLZXkpIDx0ZW11cmluLWRldkBlY2xpcHNlLm9y
Zz6JAVIEEwEIADwWIQQ7BNdTyQUNml00PzmEPEilZfjwSwUCYZO9NAIbAwULCQgH
AgMiAgEGFQoJCAsCBBYCAwECHgcCF4AACgkQhDxIpWX48Et4AggAjjJzYWuKV3nG
7ngInngl8G/m9JoHr7BmwgcQXYhdy5hVkMcUx5JLeXz2LMBUH/F2nD595hgjMabk
kVib20X8lq9RsNbdfc2hBcWU6qyHKxsIqT4boI2/XDyEzzMyyZWWNGo/27Ci7Xmj
pWu31nh0pDdPqdyWDIKojbVVnxlCRY8as8Sm+1ufi709KCi4MuwHNsUlCSwb/fju
NKeHkrHbLcHKUUIEcmTSKRWrpMYBzm1HYOGBz4xPuELwUfUp71ehfoyBZlp6RDRf
l5TYI1FmCyHuvjNhrJgWv7bOTcf8yObGY+TEUhzc4xQqCrF4ur9d3opvsuPBQsv+
Klqi5KSZgrkBDQRhk700AQgAq14okly8cFrpYVenEQPiB75AUZfKRpMduiR6IxAj
SKcH7aSoFZ9AubUEBVpZsyT5svxoEPe1i4TdbF+m9FGy42EcOlLa3ArLTj5H8FRl
UdGZB9I5mk4GptOzPM+aHMMu92vW/ZwjuS8DvOiQSp+cUmG1EqOMJSM7e/4BM71z
E+OKaVJCj79pEzhG3SK/IC/OlxxyETT66NSfYJd7Sw5R6Vr19am/uNU690W0CJ+q
VQeFpmDMr7LnfdFRIh+lJe05+PvWXeidkGjox5cbG52wf8aRIR/FgkfcFvqRMN1f
B+dVOWueloUeVAnzcUznOKmUEs7LP9ObJhYHHgup4IAU2wARAQABiQE2BBgBCAAg
FiEEOwTXU8kFDZpdND85hDxIpWX48EsFAmGTvTQCGwwACgkQhDxIpWX48EvXHQf/
Q0nZsGDXnZHiBoojeSdpkO7WBjMIP3w1GdLvRpPQrS8TfOPbZuoevzCNh38Y3gwF
yelJspvzDQrBXhgkzAGlucYg8Y7KHa5Ebm7iDgMzc37L1hYSZTYCqwd7aowfgy34
hOk3B67LffkJpIh738Oa9CtlwxQ9xcytmBmQ1fBBOwm/9IhAwHPQuydYIs4DxWbj
0MGSP4fDntU7e4UjsHNmhudDcYol0FaqdHHIIB9C/G4CzetRwHFOn3b4JwXMU7YU
6aJA3mXhi3hggMC3wkT2HHZ/TquuOdNc02fypWOCDOHz0alBBJNqoVUNFNqU3tfJ
wI4qF/KKq9BfyfucAs0ykA==
=szki
-----END PGP PUBLIC KEY BLOCK-----
"""

SHA256_RE = re.compile(r'^[0-9a-fA-F]{64}$')
SHA256_LINE_RE = re.compile(r'^([0-9a-fA-F]{64})\s+\*?(.+)$')
GPG_FORBIDDEN_STATUSES = frozenset((
    'BADSIG',
    'ERRSIG',
    'EXPSIG',
    'EXPKEYSIG',
    'REVKEYSIG',
    'NO_PUBKEY',
))


class UpdateError(Exception):
    """Raised when checking, verifying, or updating an OpenJDK archive fails."""


@dataclass(frozen=True)
class PlatformSpec:
    name: str
    adoptium_os: str
    adoptium_arch: str
    strip_macos_bundle: bool
    expected_rel_binary: str


@dataclass(frozen=True)
class JdkSpec:
    version: int
    folder: str
    is_lts: bool
    platforms: tuple


@dataclass(frozen=True)
class PackageInfo:
    platform: PlatformSpec
    name: str
    link: str
    checksum: str
    checksum_link: str
    signature_link: str
    size: int
    scm_ref: str


@dataclass(frozen=True)
class ReleaseInfo:
    feature_version: int
    release_name: str
    openjdk_version: str
    release_link: str
    timestamp: str
    scm_ref: str
    packages: dict  # platform.name -> PackageInfo


@dataclass(frozen=True)
class InstalledJdkInfo:
    vendor: str
    release_name: str
    version_display: str
    source: str
    complete_sha1s: bool
    all_platforms_verified: bool


JDK8_PLATFORMS = (
    PlatformSpec(
        name='linux-x86',
        adoptium_os='linux',
        adoptium_arch='x64',
        strip_macos_bundle=False,
        expected_rel_binary='bin/java',
    ),
    PlatformSpec(
        name='darwin-x86',
        adoptium_os='mac',
        adoptium_arch='x64',
        strip_macos_bundle=True,
        expected_rel_binary='bin/java',
    ),
)

STANDARD_PLATFORMS = (
    PlatformSpec(
        name='linux',
        adoptium_os='linux',
        adoptium_arch='x64',
        strip_macos_bundle=False,
        expected_rel_binary='bin/java',
    ),
    PlatformSpec(
        name='osx',
        adoptium_os='mac',
        adoptium_arch='aarch64',
        strip_macos_bundle=False,
        expected_rel_binary='Contents/Home/bin/java',
    ),
    PlatformSpec(
        name='windows',
        adoptium_os='windows',
        adoptium_arch='x64',
        strip_macos_bundle=False,
        expected_rel_binary='bin/java.exe',
    ),
)


def get_jdk_spec(version):
    if version == 8:
        return JdkSpec(
            version=8,
            folder='jdk8',
            is_lts=True,
            platforms=JDK8_PLATFORMS,
        )
    if version < 11:
        raise UpdateError(
            f'Unsupported JDK version {version}; expected 8 or >= 11.')
    return JdkSpec(
        version=version,
        folder=f'jdk-{version}',
        is_lts=version in LTS_JDK_VERSIONS,
        platforms=STANDARD_PLATFORMS,
    )


class HttpsOnlyRedirectHandler(urllib.request.HTTPRedirectHandler):
    """Rejects any HTTP redirect whose target is not HTTPS."""

    def redirect_request(self, req, fp, code, msg, headers, newurl):
        resolved = urllib.parse.urljoin(req.full_url, newurl)
        ensure_https_url(resolved)
        return super().redirect_request(req, fp, code, msg, headers, newurl)


HTTPS_OPENER = urllib.request.build_opener(HttpsOnlyRedirectHandler())


def ensure_https_url(url):
    parsed = urllib.parse.urlparse(url)
    if parsed.scheme != 'https' or not parsed.netloc:
        raise UpdateError(f'Refusing non-HTTPS URL: {url}')


RETRYABLE_NETWORK_ERRORS = (
    urllib.error.URLError,
    http.client.HTTPException,
    ConnectionError,
    TimeoutError,
    ssl.SSLError,
)


def is_retryable_http_error(error):
    return error.code in (429, 500, 502, 503, 504)


def request_with_retries(url,
                         action,
                         response_handler,
                         timeout,
                         accept=None,
                         on_error=None):
    ensure_https_url(url)
    headers = {'User-Agent': USER_AGENT}
    if accept:
        headers['Accept'] = accept
    for attempt in range(1, DOWNLOAD_ATTEMPTS + 1):
        req = urllib.request.Request(url, headers=headers)
        try:
            with HTTPS_OPENER.open(req, timeout=timeout) as response:
                return response_handler(response)
        except urllib.error.HTTPError as e:
            if on_error:
                on_error()
            if not is_retryable_http_error(e) or attempt == DOWNLOAD_ATTEMPTS:
                raise UpdateError(f'HTTP {e.code} {action} {url}: {e.reason}')
            delay = 2**attempt
            print(f'Transient HTTP {e.code} {action} {url}, retrying in '
                  f'{delay}s...')
            time.sleep(delay)
        except RETRYABLE_NETWORK_ERRORS as e:
            if on_error:
                on_error()
            if attempt == DOWNLOAD_ATTEMPTS:
                raise UpdateError(f'Failed while {action} {url}: {e}')
            delay = 2**attempt
            print(f'Error {action} {url} ({e}), retrying in {delay}s...')
            time.sleep(delay)
    raise UpdateError(f'Failed while {action} {url}')


def fetch_bytes(url, timeout=API_TIMEOUT_SECONDS, accept=None):
    return request_with_retries(
        url,
        action='fetching',
        response_handler=lambda response: response.read(),
        timeout=timeout,
        accept=accept,
    )


def fetch_json(url, timeout=API_TIMEOUT_SECONDS):
    raw = fetch_bytes(url, timeout=timeout, accept='application/json')
    try:
        return json.loads(raw.decode('utf-8'))
    except (UnicodeDecodeError, json.JSONDecodeError) as e:
        raise UpdateError(f'Invalid JSON response from {url}: {e}')


def download_file(url, dest_path, timeout=DOWNLOAD_TIMEOUT_SECONDS):

    def write_response(response):
        with open(dest_path, 'wb') as out:
            shutil.copyfileobj(response, out, length=1024 * 1024)

    def cleanup_partial():
        if os.path.exists(dest_path):
            os.remove(dest_path)

    request_with_retries(
        url,
        action='downloading',
        response_handler=write_response,
        timeout=timeout,
        on_error=cleanup_partial,
    )


def fetch_available_releases():
    url = f'{ADOPTIUM_API_BASE}/info/available_releases'
    return fetch_json(url)


def print_available_releases_notice(available_data, tracked_versions):
    tracked = set(tracked_versions)
    available_lts = available_data.get('available_lts_releases', [])
    untracked_lts = sorted(v for v in available_lts if v not in tracked)
    if untracked_lts:
        formatted = ', '.join(f'JDK {v}' for v in untracked_lts)
        print(f'Notice: Adoptium reports LTS release(s) not in default list: '
              f'{formatted}')
    latest_feature = available_data.get('most_recent_feature_release')
    if isinstance(latest_feature, int) and latest_feature > max(tracked):
        print(f'Notice: Adoptium reports newer latest non-LTS feature release: '
              f'JDK {latest_feature} (default list ends at JDK '
              f'{max(tracked)}).')


def select_release_from_payload(spec, releases_payload, release_name=None):
    if not isinstance(releases_payload, list) or not releases_payload:
        raise UpdateError(
            f'No GA releases returned by Adoptium for JDK {spec.version}.')

    for release in releases_payload:
        candidate_name = release.get('release_name')
        if not candidate_name:
            continue
        if release_name and candidate_name != release_name:
            continue

        version_data = release.get('version_data') or {}
        major = version_data.get('major')
        if major != spec.version:
            msg = (f'Release {candidate_name} has major version {major}, '
                   f'expected JDK {spec.version}.')
            if release_name:
                raise UpdateError(msg)
            print(f'Skipping {msg}')
            continue

        release_type = release.get('release_type')
        if release_type != 'ga':
            msg = (f'Release {candidate_name} has release_type '
                   f'{release_type!r}, expected \'ga\'.')
            if release_name:
                raise UpdateError(msg)
            print(f'Skipping {msg}')
            continue

        binaries = release.get('binaries', [])
        matched = {}
        missing = []
        for platform in spec.platforms:
            pkg_info = find_platform_package(binaries, platform)
            if pkg_info is None:
                missing.append(
                    f'{platform.name} '
                    f'({platform.adoptium_os}/{platform.adoptium_arch})')
            else:
                matched[platform.name] = pkg_info

        if missing:
            msg = (f'Skipping incomplete JDK {spec.version} release '
                   f'{candidate_name}: missing {", ".join(missing)}')
            if release_name:
                raise UpdateError(msg)
            print(msg)
            continue

        openjdk_version = version_data.get('openjdk_version', candidate_name)
        scm_refs = {p.scm_ref for p in matched.values() if p.scm_ref}
        scm_ref = next(iter(sorted(scm_refs))) if scm_refs else 'NA'
        return ReleaseInfo(
            feature_version=spec.version,
            release_name=candidate_name,
            openjdk_version=openjdk_version,
            release_link=release.get('release_link', ADOPTIUM_RELEASES_PAGE),
            timestamp=release.get('timestamp', ''),
            scm_ref=scm_ref,
            packages=matched,
        )

    if release_name:
        raise UpdateError(f'Release {release_name} not found for JDK '
                          f'{spec.version}.')
    raise UpdateError(
        f'No complete GA release found for JDK {spec.version} across all '
        f'required platforms.')


def find_platform_package(binaries, platform):
    for binary in binaries:
        if binary.get('image_type') != 'jdk':
            continue
        if binary.get('jvm_impl') != 'hotspot':
            continue
        if binary.get('heap_size') != 'normal':
            continue
        if binary.get('project', 'jdk') != 'jdk':
            continue
        if binary.get('os') != platform.adoptium_os:
            continue
        if binary.get('architecture') != platform.adoptium_arch:
            continue

        pkg = binary.get('package') or {}
        name = pkg.get('name', '')
        link = pkg.get('link', '')
        checksum = pkg.get('checksum', '')
        checksum_link = pkg.get('checksum_link', '')
        signature_link = pkg.get('signature_link', '')
        size = pkg.get('size')
        if not name or not link or not checksum or not signature_link:
            continue
        if (os.path.basename(name) != name or '/' in name or '\\' in name or
                name in ('.', '..')):
            raise UpdateError(f'Unsafe package filename from API: {name!r}')
        return PackageInfo(
            platform=platform,
            name=name,
            link=link,
            checksum=checksum.lower(),
            checksum_link=checksum_link,
            signature_link=signature_link,
            size=size if isinstance(size, int) else None,
            scm_ref=binary.get('scm_ref', ''),
        )
    return None


def fetch_target_release(spec, release_name=None):
    if release_name:
        encoded_name = urllib.parse.quote(release_name, safe='')
        url = (f'{ADOPTIUM_API_BASE}/assets/release_name/eclipse/'
               f'{encoded_name}?image_type=jdk&jvm_impl=hotspot'
               f'&heap_size=normal&project=jdk')
        data = fetch_json(url)
        payload = [data] if isinstance(data, dict) else data
        return select_release_from_payload(spec,
                                           payload,
                                           release_name=release_name)

    params = urllib.parse.urlencode({
        'heap_size': 'normal',
        'image_type': 'jdk',
        'jvm_impl': 'hotspot',
        'page_size': FEATURE_RELEASE_PAGE_SIZE,
        'project': 'jdk',
        'sort_method': 'DEFAULT',
        'sort_order': 'DESC',
        'vendor': 'eclipse',
    })
    url = (f'{ADOPTIUM_API_BASE}/assets/feature_releases/{spec.version}/ga'
           f'?{params}')
    payload = fetch_json(url)
    return select_release_from_payload(spec, payload)


def load_versions_metadata(versions_file=VERSIONS_FILE):
    if not os.path.exists(versions_file):
        return {}
    try:
        with open(versions_file, 'r', encoding='utf-8') as f:
            data = json.load(f)
    except (UnicodeDecodeError, json.JSONDecodeError) as e:
        raise UpdateError(f'Invalid JSON in {versions_file}: {e}')
    if not isinstance(data, dict):
        raise UpdateError(f'Expected JSON object in {versions_file}')
    return data


def save_versions_metadata(metadata, versions_file=VERSIONS_FILE):
    ordered_keys = sorted(
        metadata.keys(),
        key=lambda k: (metadata[k].get('feature_version', 0), k),
    )
    ordered = {k: metadata[k] for k in ordered_keys}
    parent_dir = os.path.dirname(versions_file)
    os.makedirs(parent_dir, exist_ok=True)
    fd, tmp_path = tempfile.mkstemp(prefix='.temurin_versions_',
                                    suffix='.json',
                                    dir=parent_dir)
    try:
        with os.fdopen(fd, 'w', encoding='utf-8') as f:
            json.dump(ordered, f, indent=2)
            f.write('\n')
        os.replace(tmp_path, versions_file)
    except Exception:
        if os.path.exists(tmp_path):
            os.remove(tmp_path)
        raise


def read_sha1_file(path):
    if not os.path.isfile(path):
        return None
    with open(path, 'r', encoding='utf-8') as f:
        return f.read().strip()


def read_platform_sha1s(target_dir, spec):
    sha1s = {}
    for platform in spec.platforms:
        sha1_path = os.path.join(target_dir, f'{platform.name}.tar.gz.sha1')
        sha1s[platform.name] = read_sha1_file(sha1_path)
    return sha1s


def get_host_platform(spec):
    if defines.is_linux():
        host_os = 'linux'
    elif defines.is_osx():
        host_os = 'mac'
    elif defines.is_windows():
        host_os = 'windows'
    else:
        return None
    for platform in spec.platforms:
        if platform.adoptium_os == host_os:
            return platform
    return None


def parse_release_file(path):
    values = {}
    if not os.path.isfile(path):
        return values
    with open(path, 'r', encoding='utf-8', errors='replace') as f:
        for raw_line in f:
            line = raw_line.strip()
            if not line or line.startswith('#') or '=' not in line:
                continue
            key, val = line.split('=', 1)
            key = key.strip()
            val = val.strip()
            if len(val) >= 2 and val[0] == '"' and val[-1] == '"':
                val = val[1:-1]
            values[key] = val
    return values


def parse_readme_google(path):
    values = {}
    if not os.path.isfile(path):
        return values
    with open(path, 'r', encoding='utf-8', errors='replace') as f:
        for raw_line in f:
            line = raw_line.strip()
            if not line:
                break
            if ':' in line:
                key, val = line.split(':', 1)
                values[key.strip().lower()] = val.strip()
    return values


def get_installed_jdk_info(spec,
                           metadata,
                           openjdk_dir=OPENJDK_DIR,
                           download_current=True):
    target_dir = os.path.join(openjdk_dir, spec.folder)
    sha1s = read_platform_sha1s(target_dir, spec)
    complete_sha1s = all(sha1s.values())

    entry = metadata.get(spec.folder)
    has_metadata_entry = isinstance(entry, dict)
    if complete_sha1s and has_metadata_entry:
        recorded_platforms = entry.get('platforms')
        if isinstance(recorded_platforms, dict) and all(
                isinstance(recorded_platforms.get(p.name), dict) and
                recorded_platforms[p.name].get('gcs_sha1') == sha1s[p.name]
                for p in spec.platforms):
            vendor = entry.get('vendor', 'unknown')
            release_name = entry.get('release_name', '')
            if release_name:
                return InstalledJdkInfo(
                    vendor=vendor,
                    release_name=release_name,
                    version_display=f'{vendor} {release_name}',
                    source='temurin_versions.json',
                    complete_sha1s=True,
                    all_platforms_verified=True,
                )

    if not complete_sha1s:
        missing = [name for name, val in sha1s.items() if not val]
        return InstalledJdkInfo(
            vendor='unknown',
            release_name='',
            version_display=f'missing .sha1 ({", ".join(missing)})',
            source='filesystem',
            complete_sha1s=False,
            all_platforms_verified=False,
        )

    host_platform = get_host_platform(spec)
    if host_platform is None:
        return InstalledJdkInfo(
            vendor='unknown',
            release_name='',
            version_display='unknown (no archive for host OS)',
            source='filesystem',
            complete_sha1s=True,
            all_platforms_verified=False,
        )

    platform_dir = os.path.join(target_dir, host_platform.name)
    tar_gz_file = platform_dir + '.tar.gz'
    sha1_file = tar_gz_file + '.sha1'
    success_file = platform_dir + '.success'
    if utils.should_download(platform_dir, tar_gz_file, sha1_file,
                             success_file):
        if download_current:
            utils.ensure_google_download(platform_dir, quiet=True)
        else:
            reason = ('outdated local extraction' if os.path.isdir(platform_dir)
                      else 'not downloaded locally')
            return InstalledJdkInfo(
                vendor='unknown',
                release_name='',
                version_display=f'unknown ({reason})',
                source='filesystem',
                complete_sha1s=True,
                all_platforms_verified=False,
            )

    if host_platform.adoptium_os == 'mac' and not host_platform.strip_macos_bundle:
        release_path = os.path.join(platform_dir, 'Contents', 'Home', 'release')
    else:
        release_path = os.path.join(platform_dir, 'release')
    readme_path = os.path.join(platform_dir, 'README.google')

    release_fields = parse_release_file(release_path)
    readme_fields = parse_readme_google(readme_path)

    vendor = release_fields.get('IMPLEMENTOR', '').strip() or 'unknown'
    runtime_version = (release_fields.get('JAVA_RUNTIME_VERSION') or
                       release_fields.get('FULL_VERSION') or
                       release_fields.get('JAVA_VERSION') or
                       readme_fields.get('version') or 'unknown')
    readme_version = readme_fields.get('version', '')
    release_name = readme_version if vendor == ADOPTIUM_VENDOR else ''
    version_display = f'{vendor} {runtime_version}'
    if vendor == ADOPTIUM_VENDOR:
        sync_note = ('temurin_versions.json out of sync'
                     if has_metadata_entry else 'temurin_versions.json missing')
        version_display = f'{version_display} (host only; {sync_note})'

    return InstalledJdkInfo(
        vendor=vendor,
        release_name=release_name,
        version_display=version_display,
        source=os.path.relpath(release_path, utils.REPO_ROOT),
        complete_sha1s=True,
        all_platforms_verified=False,
    )


def is_update_needed(installed, target):
    if not installed.complete_sha1s or not installed.all_platforms_verified:
        return True
    if installed.vendor != ADOPTIUM_VENDOR:
        return True
    if installed.release_name == target.release_name:
        return False
    return installed.version_display != (
        f'{ADOPTIUM_VENDOR} {target.openjdk_version}')


def compute_sha256(file_path):
    digest = hashlib.sha256()
    with open(file_path, 'rb') as f:
        while True:
            chunk = f.read(1024 * 1024)
            if not chunk:
                break
            digest.update(chunk)
    return digest.hexdigest().lower()


def parse_checksum_file(content, expected_filename):
    lines = [line.strip() for line in content.splitlines() if line.strip()]
    if not lines:
        raise UpdateError('Checksum file is empty.')
    for line in lines:
        match = SHA256_LINE_RE.match(line)
        if not match:
            raise UpdateError(f'Unexpected checksum line format: {line!r}')
        checksum, filename = match.group(1).lower(), match.group(2).strip()
        if os.path.basename(filename) == expected_filename:
            return checksum
    raise UpdateError(
        f'Checksum file did not contain an entry for {expected_filename}.')


def verify_sha256(archive_path, pkg, checksum_file_content=None):
    if not SHA256_RE.match(pkg.checksum):
        raise UpdateError(f'Invalid SHA-256 checksum from API for {pkg.name}: '
                          f'{pkg.checksum!r}')
    if pkg.size is not None:
        actual_size = os.path.getsize(archive_path)
        if actual_size != pkg.size:
            raise UpdateError(f'Size mismatch for {pkg.name}: expected '
                              f'{pkg.size} bytes, got {actual_size} bytes.')
    if checksum_file_content is not None:
        file_checksum = parse_checksum_file(checksum_file_content, pkg.name)
        if not hmac.compare_digest(file_checksum, pkg.checksum.lower()):
            raise UpdateError(
                f'Checksum mismatch between Adoptium API ({pkg.checksum}) and '
                f'.sha256.txt ({file_checksum}) for {pkg.name}.')
    actual_sha256 = compute_sha256(archive_path)
    if not hmac.compare_digest(actual_sha256, pkg.checksum.lower()):
        raise UpdateError(f'SHA-256 mismatch for {pkg.name}: expected '
                          f'{pkg.checksum}, got {actual_sha256}.')
    return actual_sha256


def parse_primary_fingerprints(list_keys_output):
    fingerprints = []
    expect_primary_fpr = False
    for line in list_keys_output.splitlines():
        parts = line.split(':')
        record_type = parts[0] if parts else ''
        if record_type == 'pub':
            expect_primary_fpr = True
        elif record_type == 'sub':
            expect_primary_fpr = False
        elif record_type == 'fpr' and expect_primary_fpr:
            if len(parts) > 9 and parts[9]:
                fingerprints.append(parts[9].upper())
            expect_primary_fpr = False
    return fingerprints


def parse_gpg_verify_status(status_output, expected_fingerprint):
    expected = expected_fingerprint.upper()
    saw_goodsig = False
    saw_validsig = False
    validsig_primary_fpr = None

    for line in status_output.splitlines():
        if not line.startswith('[GNUPG:] '):
            continue
        tokens = line.split()
        if len(tokens) < 2:
            continue
        status = tokens[1]
        if status in GPG_FORBIDDEN_STATUSES:
            raise UpdateError(f'GPG verification failed with status {line!r}.')
        if status == 'GOODSIG':
            saw_goodsig = True
        elif status == 'VALIDSIG':
            if len(tokens) < 3:
                raise UpdateError(f'Malformed VALIDSIG line: {line!r}')
            # Per GnuPG doc/DETAILS, token 11 (0-indexed including '[GNUPG:]')
            # is the primary key fingerprint; fall back to token 2 when absent.
            primary_fpr = (tokens[11]
                           if len(tokens) >= 12 else tokens[2]).upper()
            validsig_primary_fpr = primary_fpr
            if hmac.compare_digest(primary_fpr, expected):
                saw_validsig = True

    if not saw_goodsig or not saw_validsig:
        raise UpdateError(
            f'GPG signature did not match pinned key {expected} '
            f'(GOODSIG={saw_goodsig}, VALIDSIG_PRIMARY={validsig_primary_fpr}).'
        )


def create_isolated_gpg_homedir(parent_dir,
                                public_key_armor=ADOPTIUM_GPG_PUBLIC_KEY,
                                expected_fingerprint=ADOPTIUM_GPG_FINGERPRINT):
    gpg_bin = shutil.which('gpg')
    if not gpg_bin:
        raise UpdateError('gpg executable not found in PATH; cannot verify '
                          'Adoptium signatures.')
    gnupghome = os.path.join(parent_dir, 'gnupghome')
    os.makedirs(gnupghome, mode=0o700, exist_ok=True)
    os.chmod(gnupghome, 0o700)

    import_proc = subprocess.run(
        [gpg_bin, '--homedir', gnupghome, '--batch', '--quiet', '--import'],
        input=public_key_armor.encode('utf-8'),
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
    )
    if import_proc.returncode != 0:
        raise UpdateError(
            f'Failed to import Adoptium GPG public key: '
            f'{import_proc.stderr.decode("utf-8", errors="replace").strip()}')

    list_proc = subprocess.run(
        [
            gpg_bin, '--homedir', gnupghome, '--batch', '--list-keys',
            '--with-colons', '--with-fingerprint'
        ],
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
    )
    if list_proc.returncode != 0:
        raise UpdateError(
            f'Failed to list imported GPG keys: '
            f'{list_proc.stderr.decode("utf-8", errors="replace").strip()}')

    fingerprints = parse_primary_fingerprints(
        list_proc.stdout.decode('utf-8', errors='replace'))
    if fingerprints != [expected_fingerprint.upper()]:
        raise UpdateError(
            f'Imported GPG key fingerprints {fingerprints} do not match '
            f'pinned Adoptium fingerprint [{expected_fingerprint.upper()}].')
    return gpg_bin, gnupghome


def verify_gpg_signature(gpg_bin,
                         gnupghome,
                         sig_path,
                         archive_path,
                         expected_fingerprint=ADOPTIUM_GPG_FINGERPRINT):
    proc = subprocess.run(
        [
            gpg_bin,
            '--homedir',
            gnupghome,
            '--batch',
            '--keyserver-options',
            'no-auto-key-retrieve',
            '--status-fd=1',
            '--verify',
            sig_path,
            archive_path,
        ],
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
    )
    status_output = proc.stdout.decode('utf-8', errors='replace')
    stderr_output = proc.stderr.decode('utf-8', errors='replace').strip()
    if proc.returncode != 0:
        raise UpdateError(
            f'GPG verification failed for {os.path.basename(archive_path)}: '
            f'{stderr_output}')
    parse_gpg_verify_status(status_output, expected_fingerprint)


def is_strictly_within_directory(base_dir, target_path):
    base_real = os.path.realpath(base_dir)
    target_real = os.path.realpath(target_path)
    return target_real.startswith(base_real + os.sep)


def normalize_archive_relpath(member_name):
    return os.path.normpath(member_name).replace('\\', '/')


def iter_ancestor_relpaths(norm_relpath):
    parts = [p for p in norm_relpath.split('/') if p and p != '.']
    for i in range(1, len(parts)):
        yield '/'.join(parts[:i])


def validate_member_relpath(base_dir, member_name):
    if not member_name:
        raise UpdateError('Archive contains an empty member path.')
    if member_name.startswith('/') or member_name.startswith('\\'):
        raise UpdateError(f'Archive contains an absolute path: {member_name!r}')
    drive, _ = os.path.splitdrive(member_name)
    if drive:
        raise UpdateError(
            f'Archive contains a drive-prefixed path: {member_name!r}')
    norm = os.path.normpath(member_name)
    parts = norm.replace('\\', '/').split('/')
    if '..' in parts:
        raise UpdateError(
            f'Archive contains path traversal member: {member_name!r}')
    dest = os.path.abspath(os.path.join(base_dir, norm))
    base_abs = os.path.abspath(base_dir)
    if dest != base_abs and not dest.startswith(base_abs + os.sep):
        raise UpdateError(
            f'Archive member escapes extraction root: {member_name!r}')
    return dest


def validate_tar_symlink_target(member_name, norm_member_relpath, linkname,
                                symlink_relpaths):
    if not linkname:
        raise UpdateError(
            f'Archive contains an empty symlink target for {member_name!r}.')
    if os.path.isabs(linkname) or linkname.startswith('\\'):
        raise UpdateError(
            f'Archive contains absolute symlink: {member_name!r} -> '
            f'{linkname!r}')
    drive, _ = os.path.splitdrive(linkname)
    if drive:
        raise UpdateError(
            f'Archive contains drive-prefixed symlink: {member_name!r} -> '
            f'{linkname!r}')

    parent_parts = [
        p for p in norm_member_relpath.split('/')[:-1] if p and p != '.'
    ]
    current_parts = list(parent_parts)
    link_parts = [p for p in linkname.replace('\\', '/').split('/') if p]
    for idx, part in enumerate(link_parts):
        if part == '.':
            continue
        if part == '..':
            if len(current_parts) <= 1:
                raise UpdateError(
                    f'Archive symlink escapes or targets extraction root: '
                    f'{member_name!r} -> {linkname!r}')
            current_parts.pop()
        else:
            current_parts.append(part)
        # Disallow traversing through another symlinked directory component.
        if idx < len(link_parts) - 1:
            prefix = '/'.join(current_parts)
            if prefix in symlink_relpaths:
                raise UpdateError(
                    f'Archive symlink traverses through symlinked directory: '
                    f'{member_name!r} -> {linkname!r}')
    if not current_parts:
        raise UpdateError(f'Archive symlink targets extraction root: '
                          f'{member_name!r} -> {linkname!r}')


def validate_symlinks_within(root_dir):
    root_real = os.path.realpath(root_dir)
    for current_root, dirs, files in os.walk(root_dir, followlinks=False):
        for entry in list(dirs) + list(files):
            full_path = os.path.join(current_root, entry)
            if os.path.islink(full_path):
                link_target = os.readlink(full_path)
                if os.path.isabs(link_target):
                    raise UpdateError(
                        f'Extracted archive contains absolute symlink: '
                        f'{full_path} -> {link_target}')
                resolved = os.path.realpath(full_path)
                if not resolved.startswith(root_real + os.sep):
                    raise UpdateError(
                        f'Extracted archive contains escaping symlink: '
                        f'{full_path} -> {link_target}')
                if not os.path.exists(full_path):
                    raise UpdateError(
                        f'Extracted archive contains dangling symlink: '
                        f'{full_path} -> {link_target}')


def safe_extract_archive(archive_path, extract_root):
    os.makedirs(extract_root, exist_ok=True)
    if archive_path.endswith('.tar.gz') or archive_path.endswith('.tgz'):
        try:
            with tarfile.open(archive_path, 'r:gz') as tar:
                members = tar.getmembers()
                symlink_relpaths = set()
                normalized_members = []
                for member in members:
                    if (member.isdev() or member.isfifo() or member.ischr() or
                            member.isblk()):
                        raise UpdateError(
                            f'Archive contains unsupported special file: '
                            f'{member.name!r}')
                    member_dest = validate_member_relpath(
                        extract_root, member.name)
                    norm_rel = normalize_archive_relpath(member.name)
                    normalized_members.append((member, member_dest, norm_rel))
                    if member.issym():
                        symlink_relpaths.add(norm_rel)

                for member, member_dest, norm_rel in normalized_members:
                    for ancestor in iter_ancestor_relpaths(norm_rel):
                        if ancestor in symlink_relpaths:
                            raise UpdateError(
                                f'Archive member traverses through symlinked '
                                f'directory: {member.name!r}')
                    if member.issym():
                        validate_tar_symlink_target(member.name, norm_rel,
                                                    member.linkname,
                                                    symlink_relpaths)
                        link_dest = os.path.abspath(
                            os.path.join(os.path.dirname(member_dest),
                                         member.linkname))
                        if not is_strictly_within_directory(
                                extract_root, link_dest):
                            raise UpdateError(
                                f'Archive symlink escapes extraction root: '
                                f'{member.name!r} -> {member.linkname!r}')
                    elif member.islnk():
                        validate_member_relpath(extract_root, member.linkname)
                        link_norm = normalize_archive_relpath(member.linkname)
                        if link_norm in symlink_relpaths:
                            raise UpdateError(
                                f'Archive hardlink targets symlink: '
                                f'{member.name!r} -> {member.linkname!r}')
                        for ancestor in iter_ancestor_relpaths(link_norm):
                            if ancestor in symlink_relpaths:
                                raise UpdateError(
                                    f'Archive hardlink traverses through '
                                    f'symlinked directory: {member.name!r} -> '
                                    f'{member.linkname!r}')

                if sys.version_info >= (3, 12):
                    tar.extractall(path=extract_root,
                                   members=members,
                                   filter='data')
                else:
                    tar.extractall(path=extract_root, members=members)
        except tarfile.TarError as e:
            raise UpdateError(f'Failed to extract {archive_path}: {e}')
    elif archive_path.endswith('.zip'):
        try:
            with zipfile.ZipFile(archive_path, 'r') as zf:
                for info in zf.infolist():
                    validate_member_relpath(extract_root, info.filename)
                    unix_mode = (info.external_attr >> 16) & 0o170000
                    if unix_mode == stat.S_IFLNK:
                        raise UpdateError(
                            f'ZIP archive contains unsupported symlink entry: '
                            f'{info.filename!r}')
                zf.extractall(path=extract_root)
        except zipfile.BadZipFile as e:
            raise UpdateError(f'Failed to extract {archive_path}: {e}')
    else:
        raise UpdateError(f'Unsupported archive format: {archive_path}')

    validate_symlinks_within(extract_root)

    top_entries = [
        e for e in os.listdir(extract_root)
        if os.path.isdir(os.path.join(extract_root, e))
    ]
    if len(top_entries) != 1:
        raise UpdateError(
            f'Expected exactly 1 top-level directory in {archive_path}, '
            f'found {top_entries}.')
    return os.path.join(extract_root, top_entries[0])


def resolve_jdk_source_dir(extracted_top_dir, platform):
    src_dir = extracted_top_dir
    if platform.strip_macos_bundle:
        bundle_home = os.path.join(extracted_top_dir, 'Contents', 'Home')
        if os.path.isdir(bundle_home):
            src_dir = bundle_home
    expected_bin = os.path.join(src_dir, platform.expected_rel_binary)
    if not os.path.isfile(expected_bin):
        raise UpdateError(
            f'Extracted {platform.name} JDK is missing expected binary: '
            f'{platform.expected_rel_binary} (checked {expected_bin}).')
    return src_dir


def format_readme_google(spec, release):
    release_date = (release.timestamp.split('T', 1)[0]
                    if release.timestamp else 'unknown')
    return (
        f'Name: Eclipse Temurin JDK {spec.version}\n'
        f'URL: {release.release_link}\n'
        f'Version: {release.release_name}\n'
        f'Revision: {release.scm_ref}\n'
        f'Date: {release_date}\n'
        f'License: GNU General Public License, version 2, with the Classpath '
        f'Exception.\n'
        f'\n'
        f'Description:\n'
        f'Eclipse Temurin OpenJDK {spec.version} ({release.openjdk_version}) '
        f'downloaded from Adoptium\n'
        f'({ADOPTIUM_RELEASES_PAGE}) and verified with SHA-256 and GPG.\n'
        f'Symlinks have been resolved before uploading.\n')


def force_remove_readonly(func, path, _exc):
    os.chmod(path, stat.S_IWRITE | stat.S_IREAD | stat.S_IEXEC)
    func(path)


def remove_tree(path):
    if not os.path.exists(path):
        return
    if sys.version_info >= (3, 12):
        shutil.rmtree(path, onexc=force_remove_readonly)
    else:
        shutil.rmtree(path, onerror=force_remove_readonly)


def run_command(command, cwd=None):
    utils.print_cmd(command)
    try:
        subprocess.check_call(command, cwd=cwd)
    except subprocess.CalledProcessError as e:
        raise UpdateError(
            f'Command {" ".join(command)!r} failed with exit code '
            f'{e.returncode}.')


def update_jdk(spec,
               release,
               metadata,
               upload=True,
               git_add=True,
               openjdk_dir=OPENJDK_DIR,
               versions_file=VERSIONS_FILE):
    target_dir = os.path.join(openjdk_dir, spec.folder)
    if not os.path.isdir(target_dir):
        raise UpdateError(f'Target directory does not exist: {target_dir}')

    with tempfile.TemporaryDirectory(
            prefix=f'r8_openjdk_{spec.version}_') as tmp_dir:
        gpg_bin, gnupghome = create_isolated_gpg_homedir(tmp_dir)

        verified_archives = {}
        verified_sha256s = {}
        for platform in spec.platforms:
            pkg = release.packages[platform.name]
            archive_path = os.path.join(tmp_dir, pkg.name)
            sig_path = os.path.join(tmp_dir, pkg.name + '.sig')

            print(f'[{spec.folder}/{platform.name}] Downloading {pkg.link}...')
            download_file(pkg.link, archive_path)

            checksum_text = None
            if pkg.checksum_link:
                print(f'[{spec.folder}/{platform.name}] Fetching checksum '
                      f'{pkg.checksum_link}...')
                raw_checksum = fetch_bytes(pkg.checksum_link)
                try:
                    checksum_text = raw_checksum.decode('utf-8')
                except UnicodeDecodeError as e:
                    raise UpdateError(
                        f'Checksum file {pkg.checksum_link} is not valid '
                        f'UTF-8: {e}')

            print(f'[{spec.folder}/{platform.name}] Verifying SHA-256...')
            verified_sha256s[platform.name] = verify_sha256(
                archive_path, pkg, checksum_file_content=checksum_text)

            print(f'[{spec.folder}/{platform.name}] Fetching GPG signature '
                  f'{pkg.signature_link}...')
            download_file(pkg.signature_link,
                          sig_path,
                          timeout=API_TIMEOUT_SECONDS)

            print(f'[{spec.folder}/{platform.name}] Verifying GPG signature '
                  f'against pinned key {ADOPTIUM_GPG_FINGERPRINT}...')
            verify_gpg_signature(gpg_bin, gnupghome, sig_path, archive_path)

            extract_root = os.path.join(tmp_dir, f'extract_{platform.name}')
            print(f'[{spec.folder}/{platform.name}] Extracting {pkg.name}...')
            extracted_top = safe_extract_archive(archive_path, extract_root)
            verified_archives[platform.name] = resolve_jdk_source_dir(
                extracted_top, platform)

        # All platforms downloaded, verified, and extracted cleanly. Now replace
        # files in target_dir.
        utils.stop_gradle()
        readme_content = format_readme_google(spec, release)
        new_sha1s = {}
        staged_files = []

        for platform in spec.platforms:
            dest_dir = os.path.join(target_dir, platform.name)
            tar_gz_path = os.path.join(target_dir, f'{platform.name}.tar.gz')
            sha1_path = tar_gz_path + '.sha1'
            success_path = os.path.join(target_dir, f'{platform.name}.success')

            remove_tree(dest_dir)
            for path in (tar_gz_path, success_path):
                if os.path.exists(path):
                    os.remove(path)
            if upload and os.path.exists(sha1_path):
                os.remove(sha1_path)

            print(f'[{spec.folder}/{platform.name}] Copying and dereferencing '
                  f'symlinks to {dest_dir}...')
            shutil.copytree(verified_archives[platform.name],
                            dest_dir,
                            symlinks=False)
            with open(os.path.join(dest_dir, 'README.google'),
                      'w',
                      encoding='utf-8') as f:
                f.write(readme_content)

            if upload:
                try:
                    run_command([
                        'upload_to_google_storage.py',
                        '-a',
                        '--bucket',
                        'r8-deps',
                        platform.name,
                    ],
                                cwd=target_dir)
                except BaseException:
                    # upload_to_google_storage.py writes <platform>.tar.gz.sha1
                    # before uploading to GCS; remove it on failure so no .sha1
                    # points to an un-uploaded object.
                    if os.path.exists(sha1_path):
                        os.remove(sha1_path)
                    raise
                remove_tree(dest_dir)
                if os.path.exists(tar_gz_path):
                    os.remove(tar_gz_path)
                sha1_val = read_sha1_file(sha1_path)
                if not sha1_val:
                    raise UpdateError(
                        f'upload_to_google_storage.py did not produce '
                        f'{sha1_path}.')
                new_sha1s[platform.name] = sha1_val
                staged_files.append(sha1_path)

        if not upload:
            print(f'\n[{spec.folder}] Prepared locally (--no-upload). To '
                  f'upload manually, run:')
            for platform in spec.platforms:
                print(f'  (cd {target_dir}; upload_to_google_storage.py -a '
                      f'--bucket r8-deps {platform.name})')
            return

        metadata[spec.folder] = {
            'feature_version': spec.version,
            'vendor': ADOPTIUM_VENDOR,
            'release_name': release.release_name,
            'openjdk_version': release.openjdk_version,
            'scm_ref': release.scm_ref,
            'release_link': release.release_link,
            'timestamp': release.timestamp,
            'platforms': {
                platform.name: {
                    'archive': release.packages[platform.name].name,
                    'sha256': verified_sha256s[platform.name],
                    'gcs_sha1': new_sha1s[platform.name],
                } for platform in spec.platforms
            },
        }
        save_versions_metadata(metadata, versions_file=versions_file)
        staged_files.append(versions_file)

        if git_add:
            run_command(['git', 'add'] + staged_files, cwd=utils.REPO_ROOT)

        print(f'[{spec.folder}] Updated to {release.release_name}.')


def parse_jdk_versions(raw_versions):
    if not raw_versions:
        return list(DEFAULT_JDK_VERSIONS)
    parsed = []
    for item in raw_versions:
        for token in item.split(','):
            token = token.strip()
            if not token:
                continue
            try:
                version = int(token)
            except ValueError:
                raise UpdateError(f'Invalid JDK version: {token!r}')
            if version not in parsed:
                parsed.append(version)
    if not parsed:
        raise UpdateError('No valid JDK versions specified.')
    return parsed


def parse_options(argv=None):
    parser = argparse.ArgumentParser(
        description='Check and update OpenJDK binaries in third_party/openjdk '
        'from Eclipse Adoptium (Temurin).')
    parser.add_argument(
        '--check',
        action='store_true',
        help='Only check for available updates; do not download or modify '
        'files.')
    parser.add_argument(
        '--exit-code',
        '--exit_code',
        action='store_true',
        help='With --check, exit with code 2 if any JDK needs updating.')
    parser.add_argument(
        '--jdk-version',
        '--jdk_version',
        action='append',
        help='JDK feature version(s) to check/update (repeatable or '
        'comma-separated). Defaults to: %s.' %
        ','.join(str(v) for v in DEFAULT_JDK_VERSIONS))
    parser.add_argument(
        '--release-name',
        '--release_name',
        help='Specific Adoptium release name (e.g., jdk-21.0.13.1+2). '
        'Requires a single --jdk-version.')
    parser.add_argument(
        '--force',
        action='store_true',
        help='Update even if the installed version already matches the target '
        'release.')
    parser.add_argument(
        '--no-upload',
        '--no_upload',
        action='store_true',
        help='Download, verify, and extract into third_party/openjdk without '
        'uploading to GCS, updating temurin_versions.json, or running git add.')
    parser.add_argument(
        '--no-git-add',
        '--no_git_add',
        action='store_true',
        help='Do not stage updated .sha1 files and temurin_versions.json in '
        'git.')
    parser.add_argument(
        '--no-download-current',
        '--no_download_current',
        action='store_true',
        help='When falling back to inspecting local JDK directories, do not '
        'download missing archives from GCS (always implied by --check).')
    return parser.parse_args(argv)


def main(argv=None):
    args = parse_options(argv)
    try:
        versions = parse_jdk_versions(args.jdk_version)
        if args.release_name and len(versions) != 1:
            raise UpdateError(
                '--release-name requires specifying exactly one --jdk-version.')
        specs = [get_jdk_spec(v) for v in versions]

        will_modify = not args.check
        will_upload = will_modify and not args.no_upload
        if will_modify and not shutil.which('gpg'):
            raise UpdateError(
                'gpg executable not found in PATH; install gpg to verify '
                'Adoptium signatures.')
        if will_upload and not shutil.which('upload_to_google_storage.py'):
            raise UpdateError(
                'upload_to_google_storage.py not found in PATH; add '
                'depot_tools to PATH or pass --no-upload / --check.')

        if not args.jdk_version:
            try:
                available = fetch_available_releases()
                print_available_releases_notice(available, DEFAULT_JDK_VERSIONS)
            except UpdateError as e:
                print(f'Warning: Could not check available Adoptium feature '
                      f'releases: {e}')

        metadata = load_versions_metadata()
        outdated = []
        download_current = not args.check and not args.no_download_current

        for spec in specs:
            installed = get_installed_jdk_info(
                spec,
                metadata,
                download_current=download_current,
            )
            target = fetch_target_release(spec, release_name=args.release_name)
            needs_update = args.force or is_update_needed(installed, target)
            status = 'UPDATE AVAILABLE' if needs_update else 'UP TO DATE'
            print(f'{spec.folder:8s}  {status:16s}  '
                  f'current: {installed.version_display}  ->  '
                  f'target: {ADOPTIUM_VENDOR} {target.release_name}')
            if needs_update:
                outdated.append((spec, target))

        if args.check:
            if outdated:
                print(f'\n{len(outdated)} JDK(s) can be updated.')
                return 2 if args.exit_code else 0
            print('\nAll checked JDKs are up to date.')
            return 0

        if not outdated:
            print('\nAll checked JDKs are already up to date.')
            return 0

        for spec, target in outdated:
            print(f'\n=== Updating {spec.folder} to {target.release_name} ===')
            update_jdk(
                spec,
                target,
                metadata,
                upload=will_upload,
                git_add=not args.no_git_add,
            )

        print(f'\nFinished updating {len(outdated)} JDK(s).')
        return 0
    except UpdateError as e:
        print(f'Error: {e}', file=sys.stderr)
        return 1


if __name__ == '__main__':
    sys.exit(main())
