#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""在本地（国内网络）发版后同步 Gitee 代码与发行版。

为什么不在 GitHub Actions 里做：GitHub runner 在海外，跨境直连 Gitee 极不稳定
（v2.7.0 发版时 git push 直接 Connection timed out after 300038 ms；社区实测
8MB APK 上传要 10 分钟以上，单请求 300 秒超时永远传不完）。所以 CI 只负责
GitHub 构建与 Release，Gitee 侧由本脚本在本地一键完成：

  1. 把本地 main 与发版标签推到 Gitee；
  2. 调 scripts/sync_gitee_release.py 创建/更新 Gitee 发行版并上传 release APK。

用法（在仓库根目录执行）：
  python scripts/sync_to_gitee.py --tag v2.7.0
  python scripts/sync_to_gitee.py --tag v2.7.0 --apk 路径/to/apk

GITEE_TOKEN 未设置时自动从 git 凭据（git credential fill gitee.com）读取。
只依赖 Python 标准库。
"""
import argparse
import os
import shutil
import subprocess
import sys
import time
import urllib.parse
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent


def run(cmd, *, env=None, input_text=None, timeout=300):
    return subprocess.run(
        cmd, cwd=ROOT, env=env, input=input_text, text=True,
        capture_output=True, timeout=timeout,
    )


def get_token():
    token = os.environ.get("GITEE_TOKEN", "").strip()
    if token:
        return token
    env = dict(os.environ, GIT_TERMINAL_PROMPT="0")
    r = run(["git", "credential", "fill"], env=env, input_text="protocol=https\nhost=gitee.com\n\n", timeout=30)
    for line in r.stdout.splitlines():
        if line.startswith("password="):
            return line[len("password="):].strip()
    print("::error::未找到 GITEE_TOKEN，也未从 git 凭据读到 gitee.com 密码", file=sys.stderr)
    raise SystemExit(1)


def offline_env():
    """本地直连 Gitee：去掉代理环境变量，避免本机代理 502。"""
    env = dict(os.environ)
    for k in list(env):
        if k.lower() in ("http_proxy", "https_proxy", "all_proxy"):
            env.pop(k)
    env["GIT_TERMINAL_PROMPT"] = "0"
    return env


def push_refs(tag, owner, repo, token):
    env = offline_env()
    url = f"https://{owner}:{urllib.parse.quote(token, safe='')}@gitee.com/{owner}/{repo}.git"
    refspecs = [f"refs/tags/{tag}"]
    # 本地 main 存在时一并推，Gitee 代码镜像跟着走
    if run(["git", "rev-parse", "-q", "--verify", "refs/heads/main"], env=env).returncode == 0:
        refspecs.insert(0, "refs/heads/main:refs/heads/main")
    last = ""
    for attempt, wait in enumerate((5, 15, 30), start=1):
        r = run(["git", "push", url, *refspecs], env=env, timeout=180)
        out = (r.stdout + "\n" + r.stderr).replace(token, "***").strip()
        if r.returncode == 0:
            print(f"已推送 {', '.join(refspecs)} 到 Gitee")
            return
        last = out[-500:]
        print(f"第 {attempt} 次推送失败：{last}", file=sys.stderr)
        if attempt < 3:
            time.sleep(wait)
    print("::error::推送到 Gitee 失败", file=sys.stderr)
    raise SystemExit(1)


def find_apk(tag, apks):
    if apks:
        files = [Path(p) for p in apks]
    else:
        named = ROOT / "minimal" / "build" / "release-upload" / f"yishuitong-{tag}-release.apk"
        built = ROOT / "minimal" / "app" / "build" / "outputs" / "apk" / "release" / "app-release.apk"
        if named.is_file():
            files = [named]
        elif built.is_file():
            named.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(built, named)
            print(f"已复制构建产物 -> {named.relative_to(ROOT)}")
            files = [named]
        else:
            files = []
    missing = [str(f) for f in files if not f.is_file()]
    if not files or missing:
        print(f"::error::找不到要上传的 APK：{missing or '默认产物不存在，请先构建或 --apk 指定'}", file=sys.stderr)
        raise SystemExit(1)
    return files


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--tag", required=True, help="发版标签，例如 v2.7.0")
    ap.add_argument("--apk", action="append", default=[], help="要上传的 APK（可多次指定）；默认用本地 release 产物")
    ap.add_argument("--notes", default="RELEASE_NOTES.md", help="发行说明文件")
    ap.add_argument("--owner", default="Foxley")
    ap.add_argument("--repo", default="YiShuiTong")
    ap.add_argument("--no-push", action="store_true", help="跳过 git push，只同步发行版")
    args = ap.parse_args()

    env = offline_env()
    if run(["git", "rev-parse", "-q", "--verify", f"refs/tags/{args.tag}"], env=env).returncode != 0:
        print(f"::error::本地没有标签 {args.tag}，先 git tag {args.tag} 并推送到 GitHub", file=sys.stderr)
        return 1

    token = get_token()
    if not args.no_push:
        push_refs(args.tag, args.owner, args.repo, token)

    files = find_apk(args.tag, args.apk)
    notes = Path(args.notes)
    if not notes.is_absolute():
        notes = ROOT / notes
    if not notes.is_file():
        print(f"::error::找不到发行说明 {notes}", file=sys.stderr)
        return 1

    child_env = offline_env()
    child_env.update({
        "GITEE_TOKEN": token,
        "GITEE_OWNER": args.owner,
        "GITEE_REPO": args.repo,
    })
    cmd = [
        sys.executable, str(ROOT / "scripts" / "sync_gitee_release.py"),
        "--tag", args.tag,
        "--name", f"一水通 {args.tag}",
        "--notes", str(notes),
        "--owner", args.owner,
        "--repo", args.repo,
        "--files", *[str(f) for f in files],
    ]
    r = subprocess.run(cmd, cwd=ROOT, env=child_env)
    return r.returncode


if __name__ == "__main__":
    sys.exit(main())
