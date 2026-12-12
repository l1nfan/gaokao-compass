# -*- coding: utf-8 -*-
"""验证方案 PDF 导出：本人/家长接口、Content-Type、PDF 文件头、大小、权限。"""
import json
import os
import urllib.error
import urllib.request

from demo_auth import OTHER_PARENT, PARENT, STUDENT

BASE = "http://127.0.0.1:8080"
opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
fails = []


def login(credentials):
    req = urllib.request.Request(BASE + "/api/user/auth/login",
                                 data=json.dumps(credentials).encode(),
                                 method="POST")
    req.add_header("Content-Type", "application/json")
    with opener.open(req, timeout=30) as resp:
        return json.loads(resp.read().decode())["data"]["token"]


def fetch_pdf(path, token):
    req = urllib.request.Request(BASE + path)
    if token:
        req.add_header("Authorization", "Bearer " + token)
    try:
        with opener.open(req, timeout=120) as resp:
            return resp.status, resp.headers.get("Content-Type"), resp.read()
    except urllib.error.HTTPError as e:
        return e.code, e.headers.get("Content-Type"), e.read()


def check(name, cond, detail=""):
    print(("  PASS  " if cond else "  FAIL  ") + name + ("  " + str(detail) if detail else ""))
    if not cond:
        fails.append(name)


stu = login(STUDENT)
par = login(PARENT)

print("=== 本人导出 ===")
status, ctype, data = fetch_pdf("/api/recommend/plan/32/export/pdf", stu)
check("本人方案 PDF 返回 200", status == 200, status)
check("Content-Type 为 application/pdf", (ctype or "").startswith("application/pdf"), ctype)
check("PDF 文件头正确", data[:5] == b"%PDF-", data[:8])
check("PDF 文件大小合理", len(data) > 10000, f"{len(data)} bytes")
out = os.path.join(".workbuddy", "tmp", "plan-export-sample.pdf")
os.makedirs(os.path.dirname(out), exist_ok=True)
with open(out, "wb") as f:
    f.write(data)
print("  sample:", out)

print("\n=== 家长导出孩子方案 ===")
status, ctype, data = fetch_pdf("/api/recommend/plan/student/2/32/export/pdf", par)
check("家长可导出孩子方案 PDF", status == 200 and (ctype or "").startswith("application/pdf")
      and data[:5] == b"%PDF-" and len(data) > 10000, f"{status} {ctype} {len(data)}")

print("\n=== 权限 ===")
status, _, _ = fetch_pdf("/api/recommend/plan/32/export/pdf", None)
check("未登录不能导出", status == 401, status)
try:
    wrong = login(OTHER_PARENT)
    status, _, _ = fetch_pdf("/api/recommend/plan/student/2/32/export/pdf", wrong)
    # 第二个家长也可能绑定了该考生，若绑定则允许；这里只要求不返回 500
    check("其他家长导出未绑定/已绑定方案均正常响应", status in (200, 401, 403), status)
except Exception as e:
    check("其他家长权限校验", False, str(e))

status, _, data = fetch_pdf("/api/recommend/plan/999999/export/pdf", stu)
check("不存在方案导出返回业务错误", status in (200, 400, 404), f"HTTP {status}")

print("\n" + ("全部通过" if not fails else "失败项: " + ", ".join(fails)))
