# -*- coding: utf-8 -*-
"""游客免登录模式接口验收：
1. 未登录可访问院校/专业/录取/位次/公告等只读接口；
2. 未登录访问档案/推荐/方案/管理接口返回 401；
3. 登录用户访问公共接口仍正常。
"""
import json
import urllib.error
import urllib.request

from demo_auth import STUDENT

BASE = "http://127.0.0.1:8080"
opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
fails = []


def call(method, path, token=None, body=None):
    req = urllib.request.Request(BASE + path,
                                 data=json.dumps(body).encode() if body is not None else None,
                                 method=method)
    req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    try:
        with opener.open(req, timeout=60) as resp:
            return resp.status, json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        raw = e.read().decode("utf-8", "replace")
        try:
            return e.code, json.loads(raw)
        except Exception:
            return e.code, {"code": e.code, "message": raw[:200]}


def check(name, cond, detail=""):
    print(("  PASS  " if cond else "  FAIL  ") + name + ("  " + str(detail) if detail else ""))
    if not cond:
        fails.append(name)


def login(credentials):
    status, body = call("POST", "/api/user/auth/login", body=credentials)
    return body["data"]["token"] if status == 200 and body.get("code") == 0 else None


print("=== 1. 游客可读公共数据 ===")
public_paths = [
    ("/api/data/university/page?page=1&size=2", "records"),
    ("/api/data/university/filters", None),
    ("/api/data/major/page?page=1&size=2", "records"),
    ("/api/data/score/page?page=1&size=2&province=%E5%B9%BF%E4%B8%9C&examYear=2025", "records"),
    ("/api/data/ranking/page?province=%E5%B9%BF%E4%B8%9C&examYear=2025&category=%E7%89%A9%E7%90%86%E7%B1%BB&page=1&size=2", "records"),
    ("/api/data/notice", None),
]
for path, field in public_paths:
    status, body = call("GET", path)
    ok = status == 200 and body.get("code") == 0
    if ok and field:
        ok = len((body.get("data") or {}).get(field) or []) > 0
    check(f"游客 GET {path}", ok, f"{status} {body.get('code')} {body.get('message')}")

print("\n=== 2. 游客可使用智能推荐（不写入方案） ===")
status, body = call("POST", "/api/recommend/recommendation", body={
    "province": "广东", "category": "物理类", "examYear": 2025,
    "score": 600, "rank": 26988, "batch": "本科批", "limitPerLayer": 3
})
data = body.get("data") or {}
check("游客可生成推荐", status == 200 and body.get("code") == 0 and data.get("layers")
      and data.get("candidate", {}).get("fromProfile") is False,
      f"{status} {body.get('code')} {body.get('message')}")
check("游客推荐不含个人档案标记", data.get("candidate", {}).get("fromProfile") is False,
      str(data.get("candidate")))

print("\n=== 3. 游客不能访问个人/方案/管理数据 ===")
protected_paths = [
    "/api/user/profile",
    "/api/recommend/plan",
    "/api/recommend/probability",
    "/api/data/admin/stats",
]
for path in protected_paths:
    status, body = call("GET", path)
    check(f"游客 GET {path} 返回 401", status == 401 and body.get("code") == 401, f"{status} {body.get('message')}")

print("\n=== 4. 公共接口不允许写入 ===")
status, body = call("POST", "/api/data/university/page")
check("POST 公共路径未登录被拒绝", status == 401, status)

print("\n=== 4. 登录用户访问公共接口 ===")
stu = login(STUDENT)
status, body = call("GET", "/api/data/university/page?page=1&size=2", stu)
check("登录用户仍可查询院校", status == 200 and body.get("code") == 0
      and len((body.get("data") or {}).get("records") or []) == 2, f"{status} {body.get('message')}")
status, body = call("GET", "/api/data/notice", stu)
check("登录用户可读取公告", status == 200 and body.get("code") == 0, body.get("message"))

print("\n" + ("全部通过" if not fails else "失败项: " + ", ".join(fails)))
