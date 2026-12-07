#!/usr/bin/env python3
# Copyright (c) 2024, the R8 project authors. Please see the AUTHORS file
# for details. All rights reserved. Use of this source code is governed by a
# BSD-style license that can be found in the LICENSE file.

import argparse
import compiledump
import datetime
import git_utils
import hashlib
import historic_run
import json
import os
import shutil
import subprocess
import sys
import time

import run_stable_benchmark
import utils
if utils.is_bot():
    import upload_benchmark_data_to_google_storage

STABLE_BENCHMARKS = {
    'SystemUIApp': {
        'iterations': 6,
        'warmup': 2,
        'quartets': 2,
    },
    'ChromeInternalApp': {
        'iterations': 6,
        'warmup': 2,
        'quartets': 2,
    },
    'YouTubeApp': {
        'iterations': 6,
        'warmup': 0,
        'quartets': 1,
    },
}

# A collection of benchmarks that should be run on the perf bot.
EXTERNAL_BENCHMARKS = {
    'ChromeApp': {
        'targets': ['r8-full']
    },
    'ChromeAppD8Merge': {
        'targets': ['d8']
    },
    'ChromeAppPartial': {
        'targets': ['r8-full']
    },
    'CraneApp': {
        'targets': ['r8-full']
    },
    'HelloWorld': {
        'targets': ['d8']
    },
    'HelloWorldNoLib': {
        'targets': ['d8']
    },
    'HelloWorldCf': {
        'targets': ['d8']
    },
    'HelloWorldCfNoLib': {
        'targets': ['d8']
    },
    'JetLaggedApp': {
        'targets': ['r8-full']
    },
    'JetNewsApp': {
        'targets': ['r8-full']
    },
    'JetNewsAppPartial': {
        'targets': ['r8-full']
    },
    'JetCasterApp': {
        'targets': ['r8-full']
    },
    'JetChatApp': {
        'targets': ['r8-full']
    },
    'JetSnackApp': {
        'targets': ['r8-full']
    },
    'NewPipeKotlinApp': {
        'targets': ['r8-full']
    },
    'NowInAndroidApp': {
        'targets': ['d8', 'r8-full']
    },
    'NowInAndroidAppRelease': {
        'targets': ['d8']
    },
    'NowInAndroidAppIncremental': {
        'targets': ['d8'],
        'subBenchmarks': {
            'd8': ['Dex', 'Merge']
        }
    },
    'NowInAndroidAppNoJ$': {
        'targets': ['d8']
    },
    'NowInAndroidAppNoJ$Incremental': {
        'targets': ['d8'],
        'subBenchmarks': {
            'd8': ['Dex']
        }
    },
    'NowInAndroidAppNoJ$Release': {
        'targets': ['d8']
    },
    'NowInAndroidAppPartial': {
        'targets': ['r8-full']
    },
    'OwlApp': {
        'targets': ['r8-full']
    },
    'R8': {
        'targets': ['retrace']
    },
    'R8-250MB-DISK': {
        'targets': ['retrace']
    },
    'R8-250MB-MEM': {
        'targets': ['retrace']
    },
    'R8-250MB-PARTITION': {
        'targets': ['retrace']
    },
    'R8-500MB-DISK': {
        'targets': ['retrace']
    },
    'R8-500MB-MEM': {
        'targets': ['retrace']
    },
    'R8-500MB-PARTITION': {
        'targets': ['retrace']
    },
    'R8-750MB-DISK': {
        'targets': ['retrace']
    },
    'R8-750MB-MEM': {
        'targets': ['retrace']
    },
    'R8-750MB-PARTITION': {
        'targets': ['retrace']
    },
    'R8-1GB-DISK': {
        'targets': ['retrace']
    },
    'R8-1GB-MEM': {
        'targets': ['retrace']
    },
    'R8-1GB-PARTITION': {
        'targets': ['retrace']
    },
    'ReplyApp': {
        'targets': ['r8-full']
    },
    'TiviApp': {
        'targets': ['r8-full']
    },
    'TiviAppPartial': {
        'targets': ['r8-full']
    },
    'TuskyApp': {
        'targets': ['r8-full']
    },
}
# Additional external benchmarks that should only be run on the release perf bot.
EXTERNAL_RELEASE_BENCHMARKS = {
    'BookStoryApp': {
        'targets': ['r8-full']
    },
    'BookStoryAppPartial': {
        'targets': ['r8-full']
    },
    'FeederApp': {
        'targets': ['r8-full']
    },
    'FeederAppPartial': {
        'targets': ['r8-full']
    },
    'FossifyFileManagerApp': {
        'targets': ['r8-full']
    },
    'FossifyFileManagerAppPartial': {
        'targets': ['r8-full']
    },
    'KeePassDXApp': {
        'targets': ['r8-full']
    },
    'KeePassDXAppPartial': {
        'targets': ['r8-full']
    },
    'NewPipeKotlinAppPartial': {
        'targets': ['r8-full']
    },
    'OmniNotesApp': {
        'targets': ['r8-full']
    },
    'OmniNotesAppPartial': {
        'targets': ['r8-full']
    },
    'OpenTracksApp': {
        'targets': ['r8-full']
    },
    'OpenTracksAppPartial': {
        'targets': ['r8-full']
    },
    'ReadYouApp': {
        'targets': ['r8-full']
    },
    'ReadYouAppPartial': {
        'targets': ['r8-full']
    },
    'TuskyAppPartial': {
        'targets': ['r8-full']
    },
}
# A collection of internal benchmarks that should be run on the internal bot.
INTERNAL_BENCHMARKS = {
    'SystemUIApp': {
        'targets': ['r8-full'],
        'enable_perf_size': True
    },
    'SystemUIAppGc': {
        'targets': ['r8-full']
    },
    'SystemUIAppGcNoLib': {
        'alias': 'SystemUIAppGc',
        'targets': ['r8-full'],
        'variant': 'nolib'
    },
    'SystemUIAppPartial': {
        'targets': ['r8-full'],
        'enable_perf_size': True
    },
    'SystemUIAppContainerDex': {
        'targets': ['r8-full'],
        'enable_perf_size': True
    },
}
# A collection of internal benchmarks that should be run on the internal bot.
INTERNAL_SLOW_BENCHMARKS = {
    'AGSA': {
        'targets': ['r8-full'],
        'enable_perf_size': True
    },
    'ChromeInternalApp': {
        'targets': ['r8-full'],
        'enable_perf_size': True
    },
    'YouTubeApp': {
        'targets': ['r8-full'],
        'enable_perf_size': True
    },
    'YouTubeAppD8Merge': {
        'targets': ['d8']
    },
    'YouTubeAppD8MergeWithMapOutput': {
        'targets': ['d8']
    },
}
# A collection of benchmarks that should not be run on the bots, but can be used
# for running locally.
LOCAL_BENCHMARKS = {
    'ChromeAppTreeShaking': {
        'targets': ['r8-full']
    },
    'SystemUIAppTreeShaking': {
        'targets': ['r8-full']
    },
}
# A collection of build benchmarks that are tracked on CI.
# These are run using gradle_benchmark.py.
BUILD_BENCHMARKS = {
    'assemble_tests': {
        'targets': ['build']
    },
    'assemble_tests_abi_change_InternalOptions': {
        'targets': ['build']
    },
    'assemble_tests_abi_change_LambdaFactoryTest': {
        'targets': ['build']
    },
    'assemble_tests_cleaned': {
        'targets': ['build']
    },
    'assemble_tests_non_abi_change_InternalOptions': {
        'targets': ['build']
    },
    'compile_java_main': {
        'targets': ['build']
    },
    'compile_java_main_abi_change_InternalOptions': {
        'targets': ['build']
    },
    'compile_java_main_cleaned': {
        'targets': ['build']
    },
    'compile_java_main_non_abi_change_InternalOptions': {
        'targets': ['build']
    },
    'configuration_only': {
        'targets': ['build']
    },
    'r8_with_relocate_deps': {
        'targets': ['build']
    },
    'r8_with_relocate_deps_cleaned': {
        'targets': ['build']
    },
}

ALL_BENCHMARKS = {}
ALL_BENCHMARKS.update(EXTERNAL_BENCHMARKS)
ALL_BENCHMARKS.update(EXTERNAL_RELEASE_BENCHMARKS)
ALL_BENCHMARKS.update(INTERNAL_BENCHMARKS)
ALL_BENCHMARKS.update(INTERNAL_SLOW_BENCHMARKS)
ALL_BENCHMARKS.update(LOCAL_BENCHMARKS)
ALL_BENCHMARKS.update(BUILD_BENCHMARKS)
BUCKET = "r8-perf-results"
# Prefix of the weekly bundles that the perf page loads directly from the
# bucket, see get_weekly_bundle_location().
WEEKLY_PREFIX = 'weekly'
SAMPLE_BENCHMARK_RESULT_JSON = {
    'benchmark_name': '<benchmark_name>',
    'results': [{
        'code_size': 0,
        'runtime': 0
    }]
}
# Directories whose changes are ignored when deciding whether to run benchmarks
# on bots. Every entry must end with '/' because is_benchmark_ignored_path uses
# str.startswith().
BENCHMARK_IGNORED_DIRS = (
    'd8_r8/test/',
    'd8_r8/test_modules/',
    'infra/',
    'src/test/',
    'tools/',
)
assert all(d.endswith('/') for d in BENCHMARK_IGNORED_DIRS)


# Result structure on cloud storage
# gs://bucket/benchmark_results/APP/TARGET/GIT_HASH/result.json
#                                                   meta
# where results simply contains the result lines and
# meta contains information about the execution (machine)
def parse_options(argv=None):
    result = argparse.ArgumentParser()
    result.add_argument('--benchmark',
                        help='Specific benchmark(s) to measure.',
                        action='append')
    result.add_argument('--internal',
                        help='Run internal benchmarks.',
                        action='store_true',
                        default=False)
    result.add_argument('--internal-slow',
                        help='Run internal slow benchmarks.',
                        action='store_true',
                        default=False)
    result.add_argument('--iterations',
                        help='How many times run_benchmark is run.',
                        type=int,
                        default=1)
    result.add_argument('--iterations-inner',
                        help='How many iterations to run inside run_benchmark.',
                        type=int,
                        default=None)
    result.add_argument('--no-upload-benchmark-data-to-google-storage',
                        help='Skip upload to GCS.',
                        action='store_true',
                        default=False)
    result.add_argument('--outdir',
                        help='Output directory for running locally.')
    result.add_argument('--patch-ref',
                        help='The patch ref for a try run. '
                        'Should only be used from rex.py.')
    result.add_argument('--release',
                        help='Run release benchmarks.',
                        action='store_true',
                        default=bool(os.environ.get('R8_BOT_RELEASE')))
    result.add_argument(
        '--skip-if-no-relevant-changes',
        help='Skip if commit touches no benchmark-relevant files '
        '(default on bots).',
        action='store_true',
        default=utils.is_bot())
    result.add_argument('--skip-if-output-exists',
                        help='Skip if output exists.',
                        action='store_true',
                        default=False)
    result.add_argument('--runner',
                        help='The benchmark runner to use. The stable runner '
                        'records HEAD vs HEAD~1 compile timings in the same '
                        'JVM (default: default).',
                        default='default',
                        choices=['default', 'stable'])
    result.add_argument('--target',
                        help='Specific target to run on.',
                        choices=['d8', 'r8-full', 'retrace'])
    result.add_argument('--verbose',
                        help='To enable verbose logging.',
                        action='store_true',
                        default=False)
    result.add_argument('--version',
                        '-v',
                        help='Use R8 hash for the run (default local build)')
    result.add_argument('--version-jar',
                        help='The r8lib.jar for the given version.')
    result.add_argument('--quartets',
                        help='Number of ABBA quartets per JVM '
                        '(stable runner).',
                        type=int,
                        default=None)
    result.add_argument('--warmup',
                        '-w',
                        help='Number of warmup iterations to run inside '
                        'run_benchmark.',
                        type=int,
                        default=None)
    options, args = result.parse_known_args(argv)
    if options.version_jar and not options.version:
        result.error('--version-jar requires --version')
    if options.version_jar and options.runner == 'stable':
        result.error('--version-jar is not supported with --runner stable')
    if options.quartets is not None and options.runner != 'stable':
        result.error('--quartets is only supported with --runner stable')
    if options.runner == 'stable' and options.version:
        options.version = run_stable_benchmark.resolve_commit(options.version)
    if options.benchmark:
        options.benchmarks = options.benchmark
    elif options.runner == 'stable':
        options.benchmarks = list(STABLE_BENCHMARKS.keys())
    elif options.internal:
        options.benchmarks = INTERNAL_BENCHMARKS.keys()
    elif options.internal_slow:
        options.benchmarks = INTERNAL_SLOW_BENCHMARKS.keys()
    elif options.release:
        options.benchmarks = sorted(
            list(EXTERNAL_BENCHMARKS.keys()) +
            list(EXTERNAL_RELEASE_BENCHMARKS.keys()))
    else:
        options.benchmarks = EXTERNAL_BENCHMARKS.keys()
    options.is_try = options.patch_ref is not None
    options.quiet = not options.verbose
    del options.benchmark
    return options, args


def get_run_cmd(benchmark, target, variant, options, args, r8jar=None):
    base_cmd = [
        'tools/run_benchmark.py', '--benchmark', benchmark, '--target', target
    ]
    if variant == 'nolib':
        base_cmd.append('--nolib')
    else:
        assert variant == 'lib'
    if options.verbose:
        base_cmd.append('--verbose')
    if options.runner == 'stable':
        base_cmd.extend(['--runner', 'stable'])
    if options.version:
        if options.runner == 'stable':
            base_cmd.extend(['--version', options.version])
        elif r8jar is not None:
            base_cmd.extend([
                '--version', options.version, '--version-jar', r8jar, '--nolib'
            ])
    return base_cmd + args


def merge_benchmark_result_json_files(benchmark_result_json_files):
    merged_benchmark_result_json = None
    for benchmark_result_json_file in benchmark_result_json_files:
        benchmark_result_json = parse_benchmark_result_json_file(
            benchmark_result_json_file)
        if merged_benchmark_result_json is None:
            merged_benchmark_result_json = benchmark_result_json
        else:
            merge_benchmark_result_json_file(merged_benchmark_result_json,
                                             benchmark_result_json)
    return merged_benchmark_result_json


def merge_benchmark_result_json_file(merged_benchmark_result_json,
                                     benchmark_result_json):
    assert benchmark_result_json.keys() == SAMPLE_BENCHMARK_RESULT_JSON.keys()
    assert merged_benchmark_result_json[
        'benchmark_name'] == benchmark_result_json['benchmark_name']
    merged_benchmark_result_json['results'].extend(
        benchmark_result_json['results'])


def parse_benchmark_result_json_file(result_json_file):
    with open(result_json_file, 'r') as f:
        lines = f.readlines()
        return json.loads(''.join(lines))


def get_artifact_location(benchmark,
                          target,
                          version,
                          filename,
                          branch=None,
                          is_try=False):
    if version:
        if is_try:
            assert branch is None, (
                f"Expected branch to be None for try commit, "
                f"but got '{branch}' (version: {version}, benchmark: {benchmark})"
            )
            return f'try/{benchmark}/{target}/{version}/{filename}'
        if branch and branch != 'main':
            return f'branches/{branch}/{benchmark}/{target}/{version}/{filename}'
        return f'{benchmark}/{target}/{version}/{filename}'
    else:
        commit = utils.get_head_commit()
        branch = commit.branch()
        if is_try:
            assert branch is None, (
                f"Expected branch to be None for try commit, "
                f"but got '{branch}' (commit: {commit.hash()}, benchmark: {benchmark})"
            )
            return f'try/{benchmark}/{target}/{commit.hash()}/{filename}'
        if branch and branch != 'main':
            return f'branches/{branch}/{benchmark}/{target}/{commit.hash()}/{filename}'
        return f'{benchmark}/{target}/{commit.hash()}/{filename}'


def get_gs_location(filename, bucket=BUCKET):
    return f'gs://{bucket}/{filename}'


def archive_benchmark_result(benchmark, target, benchmark_result_json_files,
                             options, temp):
    result_file = os.path.join(temp, 'result_file')
    merged_result_json = merge_benchmark_result_json_files(
        benchmark_result_json_files)
    with open(result_file, 'w') as f:
        json.dump(merged_result_json, f)
    archive_output_file(result_file,
                        get_artifact_location(benchmark,
                                              target,
                                              options.version,
                                              'result.json',
                                              is_try=options.is_try),
                        outdir=options.outdir)
    return merged_result_json


# Returns the ISO week of the given timestamp as WwwYyy, e.g. W43Y26.
def get_iso_week_folder(timestamp):
    year, week, _ = datetime.datetime.fromtimestamp(
        timestamp, tz=datetime.timezone.utc).isocalendar()
    return f'W{week:02d}Y{year % 100:02d}'


# Returns a name for this perf.py run that is unique per build, target, and set
# of benchmarks, since a build can run perf.py more than once.
def get_weekly_bundle_run_name(benchmarks, target=None):
    run_id = (os.environ.get('SWARMING_TASK_ID') or
              os.environ.get('KOKORO_BUILD_ID') or f'local-{int(time.time())}')
    key = f"{target or ''}:{','.join(sorted(set(benchmarks)))}"
    benchmarks_hash = hashlib.sha1(key.encode('utf-8')).hexdigest()[:8]
    return f'{run_id}-{benchmarks_hash}'


# Weekly bundles hold all results of one target from one perf.py run on one
# commit:
#   weekly/TARGET/WwwYyy/HASH/RUN.json for main commits, in the ISO week of the
#       commit,
#   weekly/TARGET/WwwYyy/try/HASH/RUN.json for try commits, in the ISO week of
#       their merge base with main,
#   weekly/TARGET/releases/BRANCH/HASH/RUN.json for release branch commits.
def get_weekly_bundle_location(commit, target, run_name, is_try):
    if is_try:
        merge_base = git_utils.get_merge_base_with_main(commit.parent_hash())
        parent = historic_run.git_commit_from_hash(merge_base)
        week = get_iso_week_folder(parent.committer_timestamp())
        return (f'{WEEKLY_PREFIX}/{target}/{week}/try/{commit.hash()}/'
                f'{run_name}.json', merge_base)
    branch = commit.branch()
    if branch and branch != 'main':
        return (f'{WEEKLY_PREFIX}/{target}/releases/{branch}/{commit.hash()}/'
                f'{run_name}.json', None)
    week = get_iso_week_folder(commit.committer_timestamp())
    return (f'{WEEKLY_PREFIX}/{target}/{week}/{commit.hash()}/{run_name}.json',
            None)


def archive_weekly_bundle(benchmark_results,
                          temp,
                          version=None,
                          is_try=False,
                          outdir=None):
    if version:
        if not compiledump.is_hash(version):
            return
        commit = historic_run.git_commit_from_hash(version)
        if commit is None:
            return
    else:
        commit = utils.get_head_commit()
    base_commit_info = {
        'author': commit.author_name(),
        'hash': commit.hash(),
        'submitted': commit.committer_timestamp(),
        'title': commit.title(),
    }
    commit_version = commit.version()
    if commit_version:
        base_commit_info['version'] = commit_version
    run_time = int(time.time())
    for target, target_benchmarks in benchmark_results.items():
        if not target_benchmarks:
            continue
        run_name = get_weekly_bundle_run_name(target_benchmarks.keys(),
                                              target=target)
        location, parent_hash = get_weekly_bundle_location(
            commit, target, run_name, is_try)
        commit_info = dict(base_commit_info)
        if parent_hash:
            commit_info['parent_hash'] = parent_hash
        bundle = {
            'commit': commit_info,
            'run': {
                'name': run_name,
                'time': run_time,
            },
            'target': target,
            # Results by benchmark, in the format of result.json.
            'benchmarks': target_benchmarks,
        }
        bundle_file = os.path.join(temp, f'weekly_bundle_{target}.json')
        with open(bundle_file, 'w') as f:
            json.dump(bundle, f)
        archive_output_file(bundle_file, location, outdir=outdir)


def archive_output_file(file, dest, bucket=BUCKET, header=None, outdir=None):
    if outdir:
        dest_in_outdir = os.path.join(outdir, dest)
        os.makedirs(os.path.dirname(dest_in_outdir), exist_ok=True)
        shutil.copyfile(file, dest_in_outdir)
    else:
        utils.upload_file_to_cloud_storage(file,
                                           get_gs_location(dest, bucket=bucket),
                                           header=header)


def is_benchmark_ignored_path(path):
    return path.startswith(BENCHMARK_IGNORED_DIRS)


# Returns True when skipping is enabled and the target commit only touches paths
# inside BENCHMARK_IGNORED_DIRS. Fails open (returns False) when using
# --version-jar or if git lookup fails.
def should_skip_commit(options):
    if not options.skip_if_no_relevant_changes or options.version_jar:
        return False
    if options.version:
        if not compiledump.is_hash(options.version):
            return False
        commit = historic_run.git_commit_from_hash(options.version)
        if commit is None:
            return False
        commit_hash = commit.hash()
    else:
        commit_hash = utils.get_head_sha1()
    try:
        changed_files = git_utils.get_changed_files(commit_hash,
                                                    is_try=options.is_try)
    except subprocess.CalledProcessError as e:
        detail = e.stderr.strip() if e.stderr else str(e)
        print(
            f'Warning: failed to determine changed files for {commit_hash}: '
            f'{detail}',
            file=sys.stderr)
        return False
    if any(not is_benchmark_ignored_path(path) for path in changed_files):
        return False
    print(f'Skipping benchmark run: commit {commit_hash} touches no '
          'benchmark-relevant files.')
    return True


# Usage with historic_run.py:
# ./tools/historic_run.py
#     --cmd "perf.py --skip-if-output-exists --version"
#     --timeout -1
#     --top 3373fd18453835bf49bff9f02523a507a2ebf317
#     --bottom 7486f01e0622cb5935b77a92b59ddf1ca8dbd2e2
def main(argv=None):
    options, args = parse_options(argv)
    if should_skip_commit(options):
        return 0
    any_failed = False
    # Results of this run by target and benchmark, for the weekly bundle.
    weekly_bundle_results = {}
    with utils.TempDir() as temp:
        if options.version and options.runner != 'stable':
            # Download r8.jar once instead of once per run_benchmark.py invocation.
            download_options = argparse.Namespace(no_build=True, nolib=True)
            r8jar = options.version_jar or compiledump.download_distribution(
                options.version, download_options, temp)
        else:
            r8jar = None
        for benchmark in options.benchmarks:
            benchmark_info = ALL_BENCHMARKS[benchmark]
            benchmark_to_run = benchmark_info.get('alias', benchmark)
            targets = [options.target
                      ] if options.target else benchmark_info['targets']
            variant = benchmark_info.get('variant', 'lib')
            for target in targets:
                # Results of the stable runner are archived separately from
                # the results of the default runner for the same target.
                archive_target = (f'{target}-stable'
                                  if options.runner == 'stable' else target)
                sub_benchmarks = benchmark_info.get('subBenchmarks', {})
                sub_benchmarks_for_target = sub_benchmarks.get(target, [])

                if options.skip_if_output_exists:
                    assert len(sub_benchmarks_for_target) == 0, 'Unimplemented'
                    if options.outdir:
                        raise NotImplementedError
                    output = get_gs_location(
                        get_artifact_location(benchmark,
                                              archive_target,
                                              options.version,
                                              'result.json',
                                              is_try=options.is_try))
                    if utils.cloud_storage_exists(output):
                        print(f'Skipping run, {output} already exists.')
                        continue

                # Run benchmark.
                if sub_benchmarks_for_target:
                    benchmark_result_json_files = {}
                    for sub_benchmark in sub_benchmarks_for_target:
                        benchmark_result_json_files[sub_benchmark] = []
                else:
                    benchmark_result_json_files = []

                # Prepare out dir.
                temp_benchmark_target = os.path.join(temp, benchmark, target)
                os.makedirs(temp_benchmark_target)

                failed = False
                if options.runner == 'stable':
                    stable_cfg = STABLE_BENCHMARKS.get(benchmark, {})
                    iterations_inner = (options.iterations_inner
                                        if options.iterations_inner is not None
                                        else stable_cfg.get('iterations', 6))
                    warmup = (options.warmup if options.warmup is not None else
                              stable_cfg.get('warmup', 2))
                    quartets = (options.quartets if options.quartets is not None
                                else stable_cfg.get('quartets', 2))
                    extra_args = [
                        '--warmup',
                        str(warmup), '--quartets',
                        str(quartets)
                    ]
                else:
                    iterations_inner = (options.iterations_inner
                                        if options.iterations_inner is not None
                                        else 10)
                    extra_args = (['--warmup', str(options.warmup)]
                                  if options.warmup is not None else [])
                for i in range(options.iterations):
                    if not options.quiet:
                        print(
                            f'Benchmarking {benchmark} ({i+1}/{options.iterations})'
                        )
                    if sub_benchmarks_for_target:
                        benchmark_result_file = os.path.join(
                            temp_benchmark_target, f'result_{i}')
                        os.makedirs(benchmark_result_file)
                    else:
                        benchmark_result_file = os.path.join(
                            temp_benchmark_target, f'result_file_{i}')
                    iteration_cmd = get_run_cmd(
                        benchmark_to_run, target, variant, options, [
                            '--iterations',
                            str(iterations_inner), '--output',
                            benchmark_result_file
                        ] + extra_args, r8jar)
                    try:
                        subprocess.check_call(iteration_cmd)
                        if sub_benchmarks_for_target:
                            for sub_benchmark in sub_benchmarks_for_target:
                                sub_benchmark_result_file = os.path.join(
                                    benchmark_result_file,
                                    benchmark + sub_benchmark)
                                benchmark_result_json_files[
                                    sub_benchmark].append(
                                        sub_benchmark_result_file)
                        else:
                            benchmark_result_json_files.append(
                                benchmark_result_file)
                    except subprocess.CalledProcessError as e:
                        failed = True
                        any_failed = True
                        break

                if failed:
                    continue

                # Merge results and write output.
                target_results = weekly_bundle_results.setdefault(
                    archive_target, {})
                if sub_benchmarks_for_target:
                    for sub_benchmark in sub_benchmarks_for_target:
                        target_results[
                            benchmark +
                            sub_benchmark] = archive_benchmark_result(
                                benchmark + sub_benchmark, archive_target,
                                benchmark_result_json_files[sub_benchmark],
                                options, temp)
                else:
                    target_results[benchmark] = archive_benchmark_result(
                        benchmark, archive_target, benchmark_result_json_files,
                        options, temp)

                # Write metadata.
                if utils.is_bot():
                    meta_file = os.path.join(temp, "meta")
                    with open(meta_file, 'w') as f:
                        f.write("Produced by: " +
                                (os.environ.get('SWARMING_BOT_ID') or
                                 os.environ.get('KOKORO_BUILD_ID')))
                    archive_output_file(meta_file,
                                        get_artifact_location(
                                            benchmark,
                                            archive_target,
                                            options.version,
                                            'meta',
                                            is_try=options.is_try),
                                        outdir=options.outdir)

        # The weekly bundles are a new pipeline that runs next to the existing
        # one, so failing to write them must not fail the run.
        if weekly_bundle_results:
            try:
                archive_weekly_bundle(weekly_bundle_results,
                                      temp,
                                      version=options.version,
                                      is_try=options.is_try,
                                      outdir=options.outdir)
            except Exception as e:
                print(f'Warning: failed to write weekly bundle: {e}',
                      file=sys.stderr)

    # Only upload benchmark data when running on the perf bot.
    if (utils.is_bot() and
            not options.no_upload_benchmark_data_to_google_storage and
            options.runner != 'stable'):
        upload_benchmark_data_to_google_storage.run_bucket()

    if any_failed:
        return 1


if __name__ == '__main__':
    sys.exit(main())
