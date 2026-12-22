#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""把 GitHub 上的一次发版同步到 Gitee 发行版。

由 .github/workflows/minimal.yml 在推送 v* 标签、GitHub Release 发布之后调用：
  1. 按 tag 查找 Gitee 上已有的发行版，没有就创建，有就更新标题和正文（可重复执行）；
  2. 上传 APK 附件；同名附件先删后传，避免重跑时出现重复文件。

用法：
  GITEE_TOKEN=xxx python3 scripts/sync_gitee_release.py \
      --tag v2.6.0 --name "一水通 v2.6.0" --notes RELEASE_NOTES.md \
      --files minimal/out/yishuitong-v2.6.0.apk minimal/out/yishuitong-v2.6.0-release.apk

只依赖 Python 标准库，GitHub Actions 的 ubuntu runner 可直接运行。
"""
import argparse
import json
import mimetypes
import os
import sys
import urllib.error
import urllib.parse
import urllib.request
import uuid

DEFAULT_API = "https://gitee.com/api/v5"


def api(method, url, token, *, json_body=None, file_path=None):
    """发一个 Gitee API 请求，返回 (status, 解析后的响应)。失败直接抛异常。"""
    sep = "&" if "?" in url else "?"
    url = f"{url}{sep}access_token={urllib.parse.quote(token)}"
    headers = {"Accept": "application/json"}
    data = None

    if json_body is not None:
        data = json.dumps(json_body, ensure_ascii=False).encode("utf-8")
        headers["Content-Type"] = "application/json; charset=utf-8"
    elif file_path is not None:
        boundary = f"----yishuitong{uuid.uuid4().hex}"
        filename = os.path.basename(file_path)
        ctype = mimetypes.guess_type(filename)[0] or "application/octet-stream"
        chunks = [
            (
                f"--{boundary}\r\n"
                f'Content-Disposition: form-data; name="access_token"\r\n\r\n'
                f"{token}\r\n"
            ).encode("utf-8"),
            (
                f"--{boundary}\r\n"
                f'Content-Disposition: form-data; name="file"; filename="{filename}"\r\n'
                f"Content-Type: {ctype}\r\n\r\n"
            ).encode("utf-8"),
        ]
        with open(file_path, "rb") as fh:
            chunks.append(fh.read())
        chunks.append(f"\r\n--{boundary}--\r\n".encode("utf-8"))
        data = b"".join(chunks)
        headers["Content-Type"] = f"multipart/form-data; boundary={boundary}"

    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=180) as resp:
            status = resp.status
            raw = resp.read()
    except urllib.error.HTTPError as exc:
        body = exc.read().decode("utf-8", "replace")
        # 令牌在 URL 查询串里，报错时只保留接口路径
        safe_url = url.split("?")[0]
        raise RuntimeError(f"{method} {safe_url} -> HTTP {exc.code}: {body[:500]}") from None

    if not raw:
        return status, None
    try:
        return status, json.loads(raw.decode("utf-8"))
    except json.JSONDecodeError:
        return status, raw.decode("utf-8", "replace")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--tag", required=True, help="发版标签，例如 v2.6.0")
    parser.add_argument("--name", required=True, help="发行版标题")
    parser.add_argument("--notes", required=True, help="发行说明文件（Markdown）")
    parser.add_argument("--files", nargs="+", required=True, help="要上传的附件")
    parser.add_argument("--owner", default=os.environ.get("GITEE_OWNER", "Foxley"))
    parser.add_argument("--repo", default=os.environ.get("GITEE_REPO", "YiShuiTong"))
    parser.add_argument("--api", default=os.environ.get("GITEE_API_BASE", DEFAULT_API))
    args = parser.parse_args()

    token = os.environ.get("GITEE_TOKEN", "").strip()
    if not token:
        print("::warning::未配置 GITEE_TOKEN，跳过 Gitee 发行版同步")
        return 0

    missing = [f for f in args.files if not os.path.isfile(f)]
    if missing:
        print(f"::error::附件不存在: {', '.join(missing)}", file=sys.stderr)
        return 1

    with open(args.notes, encoding="utf-8") as fh:
        body = fh.read().strip()

    base = f"{args.api.rstrip('/')}/repos/{args.owner}/{args.repo}"
    _, releases = api("GET", f"{base}/releases?per_page=100", token)
    release = next(
        (r for r in (releases or []) if isinstance(r, dict) and r.get("tag_name") == args.tag),
        None,
    )

    if release is None:
        status, release = api(
            "POST",
            f"{base}/releases",
            token,
            json_body={
                "tag_name": args.tag,
                "target_commitish": "main",
                "name": args.name,
                "body": body,
                "prerelease": False,
            },
        )
        print(f"已创建 Gitee 发行版 {args.tag} (id={release.get('id')}, HTTP {status})")
    else:
        release_id = release["id"]
        api(
            "PATCH",
            f"{base}/releases/{release_id}",
            token,
            json_body={
                "tag_name": args.tag,
                "name": args.name,
                "body": body,
                "prerelease": False,
            },
        )
        print(f"已更新 Gitee 发行版 {args.tag} (id={release_id})")

    release_id = release["id"]
    _, assets = api("GET", f"{base}/releases/{release_id}/attach_files", token)
    existing = {
        a["name"]: a["id"] for a in (assets or []) if isinstance(a, dict) and a.get("name")
    }

    for path in args.files:
        filename = os.path.basename(path)
        if filename in existing:
            # 重跑时同名附件换成本次构建的版本
            api("DELETE", f"{base}/releases/{release_id}/attach_files/{existing[filename]}", token)
            print(f"  移除旧附件 {filename}")
        _, asset = api(
            "POST",
            f"{base}/releases/{release_id}/attach_files",
            token,
            file_path=path,
        )
        url = (asset or {}).get("browser_download_url", "")
        size = os.path.getsize(path)
        print(f"  已上传 {filename} ({size / 1024 / 1024:.1f} MB) {url}")

    print(f"Gitee 发行版已同步: https://gitee.com/{args.owner}/{args.repo}/releases/tag/{args.tag}")
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except Exception as exc:  # noqa: BLE001
        print(f"::error::同步 Gitee 发行版失败: {exc}", file=sys.stderr)
        sys.exit(1)
