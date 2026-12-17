#!/usr/bin/env python3
# Copyright (c) 2019, the R8 project authors. Please see the AUTHORS file
# for details. All rights reserved. Use of this source code is governed by a
# BSD-style license that can be found in the LICENSE file.

# This script is designed to run on a buildbot to build from the source
# of https://github.com/google/desugar_jdk_libs and publish to the
# r8-release Cloud Storage Bucket.
#
# These files are uploaded:
#
#   raw/desugar_jdk_libs/<VERSION>/desugar_jdk_libs.jar
#   raw/desugar_jdk_libs/<VERSION>/desugar_jdk_libs.zip
#   raw/com/android/tools/desugar_jdk_libs/<VERSION>/desugar_jdk_libs-<VERSION>.jar
#
# The first two are the raw jar file and the maven compatible zip file. The
# third is the raw jar file placed and named so that the URL
# https://storage.googleapis.com/r8-releases/raw can be treated as a maven
# repository to fetch the artifact com.android.tools:desugar_jdk_libs:1.0.0

import archive
import argparse
import create_maven_release
import defines
import git_utils
import gradle
import hashlib
import jdk
import os
import shlex
import shutil
import subprocess
import sys
import utils
import xml.etree.ElementTree as ET
import zipfile

VERSION_FILE_JDK8 = 'VERSION.txt'
VERSION_FILE_JDK11_LEGACY = 'VERSION_JDK11_LEGACY.txt'
VERSION_FILE_JDK11_MINIMAL = 'VERSION_JDK11_MINIMAL.txt'
VERSION_FILE_JDK11 = 'VERSION_JDK11.txt'
VERSION_FILE_JDK11_NIO = 'VERSION_JDK11_NIO.txt'

VERSION_MAP = {
    'jdk8': VERSION_FILE_JDK8,
    'jdk11_legacy': VERSION_FILE_JDK11_LEGACY,
    'jdk11_minimal': VERSION_FILE_JDK11_MINIMAL,
    'jdk11': VERSION_FILE_JDK11,
    'jdk11_nio': VERSION_FILE_JDK11_NIO
}

GITHUB_REPRO = 'desugar_jdk_libs'

BASE_LIBRARY_NAME = 'desugar_jdk_libs'

LIBRARY_NAME_MAP = {
    'jdk8': BASE_LIBRARY_NAME,
    'jdk11_legacy': BASE_LIBRARY_NAME,
    'jdk11_minimal': BASE_LIBRARY_NAME + '_minimal',
    'jdk11': BASE_LIBRARY_NAME,
    'jdk11_nio': BASE_LIBRARY_NAME + '_nio'
}

MAVEN_RELEASE_TARGET_MAP = {
    'jdk8': 'maven_release',
    'jdk11_legacy': 'maven_release_jdk11_legacy',
    'jdk11_minimal': 'maven_release_jdk11_minimal',
    'jdk11': 'maven_release_jdk11',
    'jdk11_nio': 'maven_release_jdk11_nio'
}

MAVEN_RELEASE_ZIP = {
    'jdk8': BASE_LIBRARY_NAME + '.zip',
    'jdk11_legacy': BASE_LIBRARY_NAME + '_jdk11_legacy.zip',
    'jdk11_minimal': BASE_LIBRARY_NAME + '_jdk11_minimal.zip',
    'jdk11': BASE_LIBRARY_NAME + '_jdk11.zip',
    'jdk11_nio': BASE_LIBRARY_NAME + '_jdk11_nio.zip'
}

MAVEN_GROUP_ID = 'com.android.tools'
POM_NS = '{http://maven.apache.org/POM/4.0.0}'

CONFIGURATION_MAP = {
    'jdk11_minimal': (
        'desugar_jdk_libs_configuration_minimal',
        utils.DESUGAR_CONFIGURATION_JDK11_MINIMAL,
        os.path.basename(utils.DESUGAR_CONFIGURATION_JDK11_MINIMAL_MAVEN_ZIP),
    ),
    'jdk11': (
        'desugar_jdk_libs_configuration',
        utils.DESUGAR_CONFIGURATION_JDK11,
        os.path.basename(utils.DESUGAR_CONFIGURATION_JDK11_MAVEN_ZIP),
    ),
    'jdk11_nio': (
        'desugar_jdk_libs_configuration_nio',
        utils.DESUGAR_CONFIGURATION_JDK11_NIO,
        os.path.basename(utils.DESUGAR_CONFIGURATION_JDK11_NIO_MAVEN_ZIP),
    ),
}

DESUGAR_JDK_LIBS_HASH_FILE = os.path.join(defines.THIRD_PARTY, 'openjdk',
                                          'desugar_jdk_libs_11',
                                          'desugar_jdk_libs_hash')


def parse_options(argv):
    result = argparse.ArgumentParser()
    result.add_argument(
        '--variant',
        help="Variant(s) to build",
        metavar=('<variants(s)>'),
        choices=['jdk8', 'jdk11_legacy', 'jdk11_minimal', 'jdk11', 'jdk11_nio'],
        default=[],
        action='append')
    result.add_argument(
        '--version',
        metavar='<version>',
        help='Expected version in VERSION*.txt for all requested variants.')
    result.add_argument('--archive-dir',
                        '--archive_dir',
                        metavar='<output directory>',
                        default=None,
                        help='Directory to write archived files into.')
    result.add_argument('--dry-run',
                        '--dry_run',
                        help='Build only, no upload to Cloud Storage.',
                        default=False,
                        action='store_true')
    result.add_argument('--github-account',
                        '--github_account',
                        help='GitHub account to clone from.',
                        default="google",
                        type=str,
                        action="store")
    result.add_argument('--build_only',
                        '--build-only',
                        help='Build desugared library without archiving.',
                        type=str,
                        action="store")
    options, args = result.parse_known_args(argv)
    return options, args


def get_version(version_file_name):
    with open(version_file_name, 'r') as version_file:
        lines = [line.strip() for line in version_file.readlines()]
        lines = [line for line in lines if not line.startswith('#')]
        if len(lines) != 1:
            raise Exception('Version file ' + version_file_name +
                            ' is expected to have exactly one line')
        version = lines[0].strip()
        utils.check_basic_semver_version(version,
                                         'in version file ' + version_file_name,
                                         allow_prerelease=True)
        return version


def archive_file(src_file,
                 storage_path,
                 dst_file,
                 options,
                 include_in_archive_dir=True,
                 upload_to_gcs=True):
    is_main = False
    if options.archive_dir and include_in_archive_dir:
        local_dst = os.path.join(
            options.archive_dir,
            archive.get_storage_path(storage_path, is_main), dst_file)
        os.makedirs(os.path.dirname(local_dst), exist_ok=True)
        shutil.copyfile(src_file, local_dst)
        print('Archived %s to %s' % (src_file, local_dst))
    if not upload_to_gcs:
        return
    destination = archive.get_upload_destination(storage_path, dst_file,
                                                 is_main)
    if options.dry_run:
        print('Dry run, not uploading %s to %s' % (src_file, destination))
    else:
        print('Uploading %s to %s' % (src_file, destination))
        utils.upload_file_to_cloud_storage(src_file, destination)
        print('File available at: %s' %
              archive.get_url(storage_path, dst_file, is_main))


def clone_desugared_library(github_account, checkout_dir,
                            desugar_jdk_libs_hash):
    git_utils.git_clone(
        'https://github.com/' + github_account + '/' + GITHUB_REPRO,
        checkout_dir)
    git_utils.git_checkout(desugar_jdk_libs_hash, checkout_dir)


def get_java_env(android_home_temp):
    java_env = dict(os.environ, JAVA_HOME=jdk.get_default_jdk_home())
    java_env['PATH'] = java_env['PATH'] + os.pathsep + os.path.join(
        jdk.get_default_jdk_home(), 'bin')
    java_env['GRADLE_OPTS'] = '-Xmx1g'
    java_env['ANDROID_HOME'] = android_home_temp
    return java_env


def set_up_fake_android_home(android_home_temp):
    # Bazel will check if 30 is present then extract android.jar from 32.
    # We copy android.jar from third_party to mimic repository structure.
    subpath = os.path.join(android_home_temp, "build-tools")
    cmd = ["mkdir", subpath]
    subprocess.check_call(cmd)
    subpath = os.path.join(subpath, "32.0.0")
    cmd = ["mkdir", subpath]
    subprocess.check_call(cmd)
    subpath = os.path.join(android_home_temp, "platforms")
    cmd = ["mkdir", subpath]
    subprocess.check_call(cmd)
    subpath30 = os.path.join(subpath, "android-30")
    cmd = ["mkdir", subpath30]
    subprocess.check_call(cmd)
    subpath = os.path.join(subpath, "android-32")
    cmd = ["mkdir", subpath]
    subprocess.check_call(cmd)
    dest = os.path.join(subpath, "android.jar")
    lib_dir = os.path.join(utils.THIRD_PARTY, "android_jar", "lib-v32")
    utils.ensure_google_download(lib_dir)
    src = os.path.join(utils.THIRD_PARTY, "android_jar", "lib-v32",
                       "android.jar")
    cmd = ["cp", src, dest]
    subprocess.check_call(cmd)


def build_desugared_library(checkout_dir, variant, version=None):
    if variant not in MAVEN_RELEASE_TARGET_MAP:
        raise Exception('Variant ' + variant + ' is not supported')
    if variant != 'jdk8' and variant != 'jdk11_legacy' and version is None:
        raise Exception('Variant ' + variant +
                        ' require version for undesugaring')
    with utils.ChangedWorkingDirectory(checkout_dir):
        with utils.TempDir() as android_home_temp:
            set_up_fake_android_home(android_home_temp)
            java_env = get_java_env(android_home_temp)
            bazel = os.path.join(utils.BAZEL_DIR, 'lib', 'bazel', 'bin',
                                 'bazel')
            cmd = [
                bazel, '--bazelrc=/dev/null', 'build', '--spawn_strategy=local',
                '--verbose_failures', MAVEN_RELEASE_TARGET_MAP[variant]
            ]
            utils.print_cmd(cmd)
            subprocess.check_call(cmd, env=java_env)
            cmd = [bazel, 'shutdown']
            utils.print_cmd(cmd)
            subprocess.check_call(cmd, env=java_env)

        # Locate the library jar and the maven zip with the jar from the
        # bazel build.
        if variant == 'jdk8':
            library_jar = os.path.join(checkout_dir, 'bazel-bin', 'src',
                                       'share', 'classes', 'java',
                                       'libjava.jar')
        else:
            # All JDK11 variants use the same library code.
            library_jar = os.path.join(checkout_dir, 'bazel-bin', 'jdk11',
                                       'src',
                                       'd8_java_base_selected_with_addon.jar')
        maven_zip = os.path.join(checkout_dir, 'bazel-bin',
                                 MAVEN_RELEASE_ZIP[variant])

        if variant != 'jdk8' and variant != 'jdk11_legacy':
            # The undesugaring is temporary...
            undesugared_maven_zip = os.path.join(checkout_dir,
                                                 'undesugared_maven')
            undesugar(variant, maven_zip, version, undesugared_maven_zip)
            undesugared_maven_zip = os.path.join(checkout_dir,
                                                 'undesugared_maven.zip')
            return (library_jar, undesugared_maven_zip)
        else:
            return (library_jar, maven_zip)


def hash_for(file, hash):
    with open(file, 'rb') as f:
        while True:
            # Read chunks of 1MB
            chunk = f.read(2**20)
            if not chunk:
                break
            hash.update(chunk)
    return hash.hexdigest()


def write_md5_for(file):
    hexdigest = hash_for(file, hashlib.md5())
    with (open(file + '.md5', 'w')) as file:
        file.write(hexdigest)


def write_sha1_for(file):
    hexdigest = hash_for(file, hashlib.sha1())
    with (open(file + '.sha1', 'w')) as file:
        file.write(hexdigest)


def undesugar(variant, maven_zip, version, undesugared_maven_zip):
    with utils.TempDir() as tmp:
        with zipfile.ZipFile(maven_zip, 'r') as zip_ref:
            zip_ref.extractall(tmp)
        desugar_jdk_libs_jar = os.path.join(
            tmp, 'com', 'android', 'tools', LIBRARY_NAME_MAP[variant], version,
            '%s-%s.jar' % (LIBRARY_NAME_MAP[variant], version))
        print(desugar_jdk_libs_jar)
        undesugared_jar = os.path.join(tmp, 'undesugared.jar')
        gradle.run_gradle([
            ':library_desugar_undesugarer:undesugarJdk11Library',
            '--args=%s' % shlex.join([desugar_jdk_libs_jar, undesugared_jar]),
            '-Pno_internal',
        ])
        # Move the undesugared jar into place (avoid packing it at zip root).
        shutil.move(undesugared_jar, desugar_jdk_libs_jar)
        write_md5_for(desugar_jdk_libs_jar)
        write_sha1_for(desugar_jdk_libs_jar)
        shutil.make_archive(undesugared_maven_zip, 'zip', tmp)
        print(undesugared_maven_zip)
        output = subprocess.check_output(
            ['ls', '-l', os.path.dirname(undesugared_maven_zip)],
            stderr=subprocess.STDOUT).decode('utf-8')
        print(output)


def must_be_existing_directory(path):
    if (not os.path.exists(path) or not os.path.isdir(path)):
        raise Exception(path + ' does not exist or is not a directory')


def verify_maven_zip(zip_path, artifact_id, version, expected_dependency=None):
    artifact_prefix = 'com/android/tools/%s/' % artifact_id
    jar_entry = '%s%s/%s-%s.jar' % (artifact_prefix, version, artifact_id,
                                    version)
    pom_entry = '%s%s/%s-%s.pom' % (artifact_prefix, version, artifact_id,
                                    version)
    with zipfile.ZipFile(zip_path, 'r') as zip_ref:
        names = set(zip_ref.namelist())
        found_versions = {
            name[len(artifact_prefix):].split('/', 1)[0]
            for name in names
            if name.startswith(artifact_prefix) and name != artifact_prefix
        }
        if found_versions != {version}:
            raise Exception(
                '%s contains versions %s, expected [%r]' %
                (os.path.basename(zip_path), sorted(found_versions), version))
        for required in (jar_entry, pom_entry):
            if required not in names:
                raise Exception('%s is missing %s' %
                                (os.path.basename(zip_path), required))
        pom_root = ET.fromstring(zip_ref.read(pom_entry).strip())

    coords = (pom_root.findtext(POM_NS + 'groupId'),
              pom_root.findtext(POM_NS + 'artifactId'),
              pom_root.findtext(POM_NS + 'version'))
    expected_coords = (MAVEN_GROUP_ID, artifact_id, version)
    if coords != expected_coords:
        raise Exception('%s POM has coordinates %s, expected %s' %
                        (os.path.basename(zip_path), coords, expected_coords))
    if expected_dependency is not None:
        dep_artifact, dep_version = expected_dependency
        deps = {(dep.findtext(POM_NS + 'groupId'),
                 dep.findtext(POM_NS + 'artifactId'),
                 dep.findtext(POM_NS + 'version'))
                for dep in pom_root.findall(POM_NS + 'dependencies/' + POM_NS +
                                            'dependency')}
        expected = (MAVEN_GROUP_ID, dep_artifact, dep_version)
        if expected not in deps:
            raise Exception(
                '%s POM dependencies %s missing expected %s' %
                (os.path.basename(zip_path), sorted(deps), expected))


def check_configuration_versions(options):
    if options.build_only:
        return {}
    config_versions = {}
    with utils.ChangedWorkingDirectory(utils.REPO_ROOT):
        for v in options.variant:
            if v not in CONFIGURATION_MAP:
                continue
            expected_name, config_json, _ = CONFIGURATION_MAP[v]
            (name, version) = utils.desugar_configuration_name_and_version(
                config_json, False)
            if name != expected_name:
                raise Exception('Configuration %s has name %s, expected %s' %
                                (config_json, name, expected_name))
            if options.version and version != options.version:
                raise Exception('Configuration %s has version %s, expected %s' %
                                (config_json, version, options.version))
            config_versions[v] = version
    return config_versions


def check_versions_and_destinations(options, checkout_dir, config_versions):
    versions = {
        v: get_version(os.path.join(checkout_dir, VERSION_MAP[v]))
        for v in options.variant
    }
    if options.version:
        mismatched = {
            v: ver for v, ver in versions.items() if ver != options.version
        }
        if mismatched:
            raise Exception('Version mismatch for expected %s: %s' %
                            (options.version, mismatched))
    config_mismatched = {
        v: (versions[v], config_versions[v])
        for v in config_versions
        if versions[v] != config_versions[v]
    }
    if config_mismatched:
        raise Exception('Library/configuration version mismatch: %s' %
                        config_mismatched)
    if not options.build_only and not options.dry_run:
        for v in options.variant:
            version = versions[v]
            for storage_path in (LIBRARY_NAME_MAP[v] + '/' + version,
                                 utils.get_maven_path(LIBRARY_NAME_MAP[v],
                                                      version)):
                destination = archive.get_version_destination(
                    'gs://', storage_path, False)
                if utils.cloud_storage_exists(destination):
                    raise Exception(
                        'Target archive directory %s already exists' %
                        destination)
    return versions


def build_configuration_zips(variants, versions, stage_dir):
    config_variants = [v for v in variants if v in CONFIGURATION_MAP]
    if not config_variants:
        return {}
    gradle.run_gradle([utils.GRADLE_TASK_DOWNLOAD_DEPS, '-Pno_internal'])
    gradle.run_gradle([utils.GRADLE_TASK_R8, '-Pno_internal'])
    config_zips = {}
    with utils.ChangedWorkingDirectory(utils.REPO_ROOT):
        for v in config_variants:
            config_name, config_json, config_zip_name = CONFIGURATION_MAP[v]
            out_zip = os.path.join(stage_dir, config_zip_name)
            create_maven_release.generate_desugar_configuration_maven_zip(
                out_zip, config_json, utils.DESUGAR_IMPLEMENTATION_JDK11,
                utils.LIBRARY_DESUGAR_CONVERSIONS_ZIP)
            verify_maven_zip(out_zip, config_name, versions[v])
            config_zips[v] = out_zip
    return config_zips


def main(argv):
    (options, args) = parse_options(argv)
    if (len(args) > 0):
        raise Exception('Unsupported arguments')
    if not utils.is_bot() and not (options.dry_run or options.build_only):
        raise Exception('You are not a bot, don\'t archive builds. ' +
                        'Use --dry-run or --build-only to test locally')
    if options.build_only:
        must_be_existing_directory(options.build_only)
    if utils.is_bot():
        archive.set_r_limit_to_max()

    config_versions = check_configuration_versions(options)

    # Make sure bazel is extracted in third_party.
    utils.ensure_google_download(utils.BAZEL_DIR)
    utils.ensure_google_download(utils.JAVA8_DIR)
    gradle.ensure_deps()
    utils.ensure_google_download(utils.DESUGAR_JDK_LIBS_11_DIR)

    with open(DESUGAR_JDK_LIBS_HASH_FILE, 'r') as input_hash:
        desugar_jdk_libs_hash = input_hash.readline().strip()
    with utils.TempDir() as checkout_dir, utils.TempDir() as stage_dir:
        clone_desugared_library(options.github_account, checkout_dir,
                                desugar_jdk_libs_hash)
        versions = check_versions_and_destinations(options, checkout_dir,
                                                   config_versions)
        if options.build_only:
            for v in options.variant:
                (library_jar,
                 maven_zip) = build_desugared_library(checkout_dir, v,
                                                      versions[v])
                shutil.copyfile(
                    library_jar,
                    os.path.join(options.build_only,
                                 os.path.basename(library_jar)))
                shutil.copyfile(
                    maven_zip,
                    os.path.join(options.build_only,
                                 os.path.basename(maven_zip)))
            return

        # Build and verify all artifacts before uploading anything to GCS.
        staged_libraries = {}
        for v in options.variant:
            version = versions[v]
            (library_jar,
             maven_zip) = build_desugared_library(checkout_dir, v, version)
            lib_name = LIBRARY_NAME_MAP[v]
            staged_jar = os.path.join(stage_dir, lib_name + '.jar')
            staged_zip = os.path.join(stage_dir, MAVEN_RELEASE_ZIP[v])
            shutil.copyfile(library_jar, staged_jar)
            shutil.copyfile(maven_zip, staged_zip)
            expected_dep = (CONFIGURATION_MAP[v][0],
                            version) if v in CONFIGURATION_MAP else None
            verify_maven_zip(staged_zip,
                             lib_name,
                             version,
                             expected_dependency=expected_dep)
            staged_libraries[v] = (staged_jar, staged_zip)

        staged_configs = build_configuration_zips(options.variant, versions,
                                                  stage_dir)

        for v in options.variant:
            version = versions[v]
            lib_name = LIBRARY_NAME_MAP[v]
            staged_jar, staged_zip = staged_libraries[v]
            storage_path = lib_name + '/' + version
            archive_file(staged_jar, storage_path, lib_name + '.jar', options)
            archive_file(staged_zip, storage_path, MAVEN_RELEASE_ZIP[v],
                         options)
            archive_file(staged_jar,
                         utils.get_maven_path(lib_name, version),
                         '%s-%s.jar' % (lib_name, version),
                         options,
                         include_in_archive_dir=False)
            if v in staged_configs:
                config_name, _, config_zip_name = CONFIGURATION_MAP[v]
                archive_file(staged_configs[v],
                             config_name + '/' + version,
                             config_zip_name,
                             options,
                             upload_to_gcs=False)


if __name__ == '__main__':
    sys.exit(main(sys.argv[1:]))
