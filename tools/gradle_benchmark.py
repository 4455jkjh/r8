#!/usr/bin/env python3
# Copyright (c) 2026, the R8 project authors. Please see the AUTHORS file
# for details. All rights reserved. Use of this source code is governed by a
# BSD-style license that can be found in the LICENSE file.
import argparse
import contextlib
import csv
import json
import os
import shutil
import subprocess
import sys
import tempfile

import git_utils
import gradle
import perf
import utils


def get_profiler_executable():
    if utils.is_windows():
        return os.path.join(GRADLE_PROFILER_BIN, 'gradle-profiler.bat')
    else:
        return os.path.join(GRADLE_PROFILER_BIN, 'gradle-profiler')


GRADLE_PROFILER_DIR = os.path.join(utils.THIRD_PARTY, 'gradle-profiler',
                                   'gradle-profiler-0.24.0')
GRADLE_PROFILER_BIN = os.path.join(GRADLE_PROFILER_DIR, 'bin')


def ensure_deps():
    gradle.ensure_deps()
    utils.ensure_google_download(GRADLE_PROFILER_DIR)


def _worktree_parent_dir():
    sys_tmp = tempfile.gettempdir()
    try:
        if os.stat(sys_tmp).st_dev == os.stat(utils.REPO_ROOT).st_dev:
            return sys_tmp
    except OSError:
        pass
    local_tmp = os.path.join(utils.REPO_ROOT, 'tmp')
    os.makedirs(local_tmp, exist_ok=True)
    return local_tmp


class TemporaryWorktree:

    def __init__(self, sha):
        self._sha = sha
        self._dir = None

    def __enter__(self):
        self._dir = tempfile.mkdtemp(prefix='r8-gradle-bench-wt-',
                                     dir=_worktree_parent_dir())
        try:
            subprocess.check_call([
                'git', 'worktree', 'add', '--detach', '--force', self._dir,
                self._sha
            ],
                                  cwd=utils.REPO_ROOT)
        except Exception:
            self._cleanup()
            raise
        return self._dir

    def __exit__(self, *_):
        self._cleanup()

    def _cleanup(self):
        if not self._dir:
            return
        shutil.rmtree(self._dir, ignore_errors=True)
        subprocess.call(['git', 'worktree', 'prune'],
                        cwd=utils.REPO_ROOT,
                        stdout=subprocess.DEVNULL,
                        stderr=subprocess.DEVNULL)
        self._dir = None


def resolve_commit(ref):
    try:
        return git_utils.resolve_revision(f'{ref}^{{commit}}')
    except subprocess.CalledProcessError:
        raise SystemExit(f'Failed to resolve git revision: {ref}')


def ensure_checkout_deps(checkout_dir):
    # EnsureDeps was used before commit e9e8d8af35.
    subprocess.check_call([
        sys.executable, '-c',
        'import sys; sys.path.insert(0, "tools"); import gradle; '
        '(getattr(gradle, "ensure_deps", None) or gradle.EnsureDeps)()'
    ],
                          cwd=checkout_dir)


def get_checkout_java_env(checkout_dir):
    if os.path.realpath(checkout_dir) == os.path.realpath(utils.REPO_ROOT):
        return gradle.get_java_env(None)
    # GetJavaEnv was used before commit e9e8d8af35.
    out = subprocess.check_output([
        sys.executable, '-c',
        'import json, sys; sys.path.insert(0, "tools"); import gradle; '
        'fn = getattr(gradle, "get_java_env", None) or gradle.GetJavaEnv; '
        'print(json.dumps(dict(fn(None))))'
    ],
                                  cwd=checkout_dir,
                                  text=True)
    return json.loads(out.splitlines()[-1])


def run_gradle_profiler(cwd, benchmark_name, scenario_file, local_output_dir,
                        tmp_gradle_home, just_once, run_specific, trace,
                        throw_on_failure):
    abs_cwd = os.path.abspath(cwd)
    cmd = [get_profiler_executable(), '--benchmark']
    # Title in html report.
    cmd.extend(['--title', benchmark_name])
    # Point to the checkout under test.
    cmd.extend(['--project-dir', abs_cwd])
    # Point to gradle executable in the checkout under test.
    cmd.extend(
        ['--gradle-version',
         os.path.join(abs_cwd, 'third_party', 'gradle')])
    # Point to temporary gradle home (to not use local gradle properties).
    cmd.extend(['--gradle-user-home', os.path.abspath(tmp_gradle_home)])
    # Overwrite scenario benchmark loop count if set.
    if just_once:
        # The profiler requires warmups >= 1.
        cmd.extend(['--warmups', '1'])
        cmd.extend(['--iterations', '1'])
    if trace:
        cmd.extend(['--build-ops-trace'])
    # Set output directory.
    cmd.extend(['--output-dir', os.path.abspath(local_output_dir)])
    # Point to benchmark scenarios in the current checkout.
    cmd.extend(['--scenario-file', os.path.abspath(scenario_file)])
    # Either run the performance group or the specified scenario.
    if run_specific:
        cmd.extend([run_specific])
    else:
        cmd.extend(['--group', 'performance-suite'])
    env = get_checkout_java_env(abs_cwd)
    env['R8_BENCHMARK_TOOLS_DIR'] = os.path.abspath(utils.TOOLS_DIR)
    utils.print_cmd(cmd)
    with utils.ChangedWorkingDirectory(abs_cwd):
        return_value = subprocess.call(cmd, env=env)
    if throw_on_failure and return_value != 0:
        raise Exception('failed to run gradle benchmarks')
    return return_value


def parse_options():
    parser = argparse.ArgumentParser(description='Benchmark gradle.')
    parser.add_argument('--just-once',
                        help='Only run each benchmark once.',
                        default=False,
                        action='store_true')
    parser.add_argument('--scenario',
                        help='Run a specific benchmark scenario.',
                        default=None)
    parser.add_argument(
        '--commit',
        help='Benchmark this git revision in a temporary worktree using the '
        'current harness, scenarios, and init scripts.',
        default=None)
    parser.add_argument('--upload-benchmark-data-to-google-storage',
                        help='Uploads the benchmark data.',
                        default=False,
                        action='store_true')
    parser.add_argument('--perfetto-trace',
                        help='Emit a perfetto trace for each benchmark.',
                        default=False,
                        action='store_true')
    parser.add_argument(
        '--skip-benchmarks',
        help='Skips the benchmarking but performs uploading and so on.',
        default=False,
        action='store_true')
    parser.add_argument(
        '--output-dir',
        help='If upload is enabled, the output is instead stored here.',
        default=None)
    parser.add_argument(
        '--profiler-output-dir',
        help=
        'stores the immediate output of gradle-profiler in the given directory.',
        default=None)
    args = parser.parse_args()
    if args.commit and args.upload_benchmark_data_to_google_storage:
        parser.error('--commit cannot be combined with '
                     '--upload-benchmark-data-to-google-storage')
    if args.commit and args.skip_benchmarks:
        parser.error('--commit cannot be combined with --skip-benchmarks')
    return args


# Upload to google storage unless a outdir is specified.
def upload_benchmark(csv_path, outdir=None):
    benchmark_data = read_benchmark_csv(csv_path)
    build_results = {}
    for runs in benchmark_data:
        build_results[runs['benchmark']] = upload_run(runs['benchmark'],
                                                      runs['warmups'],
                                                      runs['iterations'],
                                                      outdir)
    if build_results:
        try:
            with utils.TempDir() as temp:
                perf.archive_weekly_bundle({'build': build_results},
                                           temp,
                                           outdir=outdir)
        except Exception as e:
            print(f'Warning: failed to write weekly bundle: {e}',
                  file=sys.stderr)


# Upload to google storage unless a outdir is specified.
def upload_run(benchmark_name, warmups, iterations, outdir):
    with utils.TempDir() as temp:
        output_file = os.path.join(temp, 'result.json')
        target_name = "build"
        # Write benchmark results.
        result_json = write_benchmark_output_to_file(output_file,
                                                     benchmark_name, warmups,
                                                     iterations)
        benchmark_dest = perf.get_artifact_location(benchmark=benchmark_name,
                                                    target=target_name,
                                                    version=None,
                                                    filename="result.json")
        perf.archive_output_file(output_file, benchmark_dest, outdir=outdir)

        # Write metadata.
        if utils.is_bot():
            meta_file = os.path.join(temp, "meta")
            with open(meta_file, 'w') as f:
                f.write("Produced by: " + (os.environ.get('SWARMING_BOT_ID') or
                                           os.environ.get('KOKORO_BUILD_ID')))
            meta_dest = perf.get_artifact_location(benchmark=benchmark_name,
                                                   target=target_name,
                                                   version=None,
                                                   filename='meta')
            perf.archive_output_file(meta_file, meta_dest, outdir=outdir)
        return result_json


# The csv file looks something like this
# (note that measured build columns can be missing data):
#     scenario,configuration,rerun_main_compile_java
#     version,Gradle 8.12.1,Gradle 8.12.1
#     tasks,default tasks,:main:compileJava
#     value,total execution time,total execution time
#     warm-up build #1,16485.13,110125.02
#     warm-up build #2,3406.78,4113.01
#     measured build #1,2785.97,3464.33
#     measured build #2,2758.61,3278.68
#     measured build #3,,3831.12
def read_benchmark_csv(csv_path):
    with open(csv_path, 'r') as f:
        reader = csv.DictReader(f)
        scenarios = [h for h in reader.fieldnames if h != 'scenario']
        data = {s: {'warmups': [], 'iterations': []} for s in scenarios}
        for row in reader:
            tag = row['scenario']
            for s in scenarios:
                val = row[s]
                if not val:
                    continue
                try:
                    num_val = float(val)
                except ValueError:
                    continue
                if 'warm-up' in tag:
                    data[s]['warmups'].append(num_val)
                elif 'measured' in tag:
                    data[s]['iterations'].append(num_val)

        return [{
            'benchmark': s,
            'warmups': data[s]['warmups'],
            'iterations': data[s]['iterations']
        } for s in scenarios]


def write_benchmark_output_to_file(path, benchmark_name, warmups, iterations):
    result_json = {
        'benchmark_name': benchmark_name,
        'results': [{
            'runtime': convert_ms_to_ns(time)
        } for time in iterations],
        'warmup': [{
            'runtime': convert_ms_to_ns(time)
        } for time in warmups]
    }
    with open(path, 'w') as f:
        json.dump(result_json, f)
    return result_json


def convert_ms_to_ns(time):
    return int(time * 1_000_000)


# Stores the immediate profiler output in profiler_output_dir.
def run_gradle_profiler_with_output_dir(args, profiler_output_dir):
    scenario_file = os.path.join(utils.TOOLS_DIR, 'gradle_benchmark.scenarios')
    with utils.TempDir() as temp_gradle_home:
        csv_path = os.path.join(profiler_output_dir, 'benchmark.csv')
        if not args.skip_benchmarks:
            sha = resolve_commit(args.commit) if args.commit else None
            ensure_deps()
            checkout_ctx = (TemporaryWorktree(sha)
                            if sha else contextlib.nullcontext(utils.REPO_ROOT))
            benchmark_name = (f'R8 build benchmarks ({sha[:8]})'
                              if sha else 'R8 build benchmarks')
            with checkout_ctx as checkout_dir:
                if sha:
                    ensure_checkout_deps(checkout_dir)
                run_gradle_profiler(cwd=checkout_dir,
                                    benchmark_name=benchmark_name,
                                    scenario_file=scenario_file,
                                    local_output_dir=profiler_output_dir,
                                    tmp_gradle_home=temp_gradle_home,
                                    just_once=args.just_once,
                                    run_specific=args.scenario,
                                    trace=args.perfetto_trace,
                                    throw_on_failure=True)
        if args.upload_benchmark_data_to_google_storage:
            upload_benchmark(csv_path, args.output_dir)
        if utils.is_bot():
            print("""
To generate a perfetto graph locally, use

  tools/gradle_benchmark.py --perfetto-trace --profiler-output-dir=gradle_benchmark_output/ --scenario=<benchmark_name>

The trace is in gradle_benchmark_output/<benchmark_name>.perfetto.proto.
""")


def main():
    args = parse_options()
    if args.profiler_output_dir:
        run_gradle_profiler_with_output_dir(
            args, os.path.abspath(args.profiler_output_dir))
    else:
        with utils.TempDir() as temp_output_dir:
            run_gradle_profiler_with_output_dir(args, temp_output_dir)
    return 0


if __name__ == '__main__':
    sys.exit(main())
