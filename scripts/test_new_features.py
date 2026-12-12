# -*- coding: utf-8 -*-
"""新功能验收：家庭偏好问卷、方案分享码/复制/重命名、修改密码、公告。

本机模拟邮箱注册临时考生，测试结束后输出账号信息供清理。
"""
import json
import urllib.error
import urllib.parse
import urllib.request

from demo_auth import register_student, temporary_email

BASE = "http://127.0.0.1:8080"
opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
fails = []
email = temporary_email()
password = "abc12345"
new_password = "xyz98765"


def call(method, path, token=None, body=None):
    req = urllib.request.Request(BASE + path, data=json.dumps(body).encode() if body is not None else None,
                                 method=method)
    req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    try:
        with opener.open(req, timeout=120) as resp:
            return json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        raw = e.read().decode("utf-8", "replace")
        try:
            return json.loads(raw)
        except Exception:
            return {"code": e.code, "message": raw[:200]}


def check(name, cond, detail=""):
    print(("  PASS  " if cond else "  FAIL  ") + name + ("  " + str(detail) if detail else ""))
    if not cond:
        fails.append(name)


r = register_student(call, email, password)
check("注册临时考生", r.get("code") == 0, r.get("message"))
if fails:
    raise SystemExit(1)
username = r["data"]["username"]
r = call("POST", "/api/user/auth/login", body={"email": email, "password": password})
token = r["data"]["token"] if r.get("code") == 0 else None
check("临时考生登录", bool(token), r.get("message"))

print("\n=== 1. 家庭偏好问卷 ===")
profile_payload = {
    "realName": "功能测试", "province": "广东", "examYear": 2025, "category": "物理类",
    "subjectChoice": "物理+化学+生物", "score": 600, "rankNo": 26988, "targetBatch": "本科批",
    "preferredProvinces": "广东,江苏", "preferredMajors": "计算机,软件",
    "preferredCities": "广州,深圳", "maxTuition": 8000, "preferenceNote": "优先省内"
}
r = call("PUT", "/api/user/profile", token, profile_payload)
check("保存家庭偏好问卷", r.get("code") == 0, r.get("message"))
p = call("GET", "/api/user/profile", token).get("data") or {}
check("回读家庭偏好", p.get("preferredProvinces") == "广东,江苏" and p.get("preferredMajors") == "计算机,软件",
      f"provinces={p.get('preferredProvinces')} majors={p.get('preferredMajors')}")

print("\n=== 2. 推荐自动应用家庭偏好 ===")
r = call("POST", "/api/recommend/recommendation", token,
         {"province": "广东", "category": "物理类", "examYear": 2025, "score": 600, "limitPerLayer": 2})
d = r.get("data") or {}
applied = d.get("preferencesApplied") or {}
check("推荐成功", r.get("code") == 0, r.get("message"))
check("返回已应用偏好", applied.get("provinces") == ["广东", "江苏"] and applied.get("majors") == ["计算机", "软件"],
      str(applied))
if d.get("layers"):
    all_items = []
    for key in ("chong", "wen", "bao"):
        all_items.extend((d["layers"][key] or {}).get("items") or [])
    check("推荐结果只含意向专业", all_items and all(
        "计算机" in (it.get("majorName") or "") or "软件" in (it.get("majorName") or "") for it in all_items),
        [it.get("majorName") for it in all_items[:3]])

print("\n=== 3. 方案分享 / 复制 / 重命名 ===")
r = call("POST", "/api/recommend/plan", token,
         {"name": "功能测试方案", "province": "广东", "examYear": 2025, "category": "物理类", "score": 600})
plan_id = (r.get("data") or {}).get("id")
check("创建方案", r.get("code") == 0 and plan_id, r.get("message"))
call("POST", f"/api/recommend/plan/{plan_id}/item", token,
     {"schoolName": "华南师范大学", "majorName": "计算机科学与技术", "batch": "本科批"})
r = call("GET", f"/api/recommend/plan/{plan_id}/share", token)
check("初始未分享", r.get("code") == 0 and not (r.get("data") or {}).get("shareCode"), str(r.get("data")))
r = call("POST", f"/api/recommend/plan/{plan_id}/share", token)
share = r.get("data") or {}
share_code = share.get("shareCode")
check("生成分享码", r.get("code") == 0 and share_code and len(share_code) == 8, str(share))
r = call("GET", f"/api/recommend/share/{share_code}")  # 不带 token，公开访问
shared = r.get("data") or {}
check("未登录可凭分享码查看", r.get("code") == 0 and shared.get("name") == "功能测试方案"
      and shared.get("readOnly") is True and len(shared.get("items") or []) == 1, r.get("message"))
shared_json = json.dumps(shared, ensure_ascii=False)
check("分享内容不含用户隐私字段",
      all(value not in shared_json for value in ('"userId"', '"email"', '"username"', email, username)))
r = call("POST", f"/api/recommend/plan/{plan_id}/duplicate", token)
copy_id = (r.get("data") or {}).get("id")
check("复制方案", r.get("code") == 0 and copy_id and copy_id != plan_id,
      f"copy={copy_id} items={len((r.get('data') or {}).get('items') or [])}")
r = call("PUT", f"/api/recommend/plan/{plan_id}", token, {"name": "重命名后的方案"})
check("重命名方案", r.get("code") == 0 and (r.get("data") or {}).get("name") == "重命名后的方案", r.get("message"))
r = call("DELETE", f"/api/recommend/plan/{plan_id}/share", token)
check("取消分享", r.get("code") == 0, r.get("message"))
r = call("GET", f"/api/recommend/share/{share_code}")
check("取消后分享码失效", r.get("code") != 0, r.get("message"))

print("\n=== 4. 公告接口 ===")
r = call("GET", "/api/data/notice", token)
check("登录用户可读取公告", r.get("code") == 0 and (r.get("data") or {}).get("notice"), str(r.get("data")))

print("\n=== 5. 修改密码 ===")
r = call("POST", "/api/user/auth/change-password", token,
         {"oldPassword": password, "newPassword": new_password})
check("修改密码成功", r.get("code") == 0, r.get("message"))
r = call("POST", "/api/user/auth/login", body={"email": email, "password": password})
check("旧密码失效", r.get("code") != 0, r.get("message"))
r = call("POST", "/api/user/auth/login", body={"email": email, "password": new_password})
new_token = r["data"]["token"] if r.get("code") == 0 else None
check("新密码可登录", bool(new_token), r.get("message"))
r = call("POST", "/api/user/auth/change-password", new_token,
         {"oldPassword": new_password, "newPassword": new_password})
check("新旧密码相同时拒绝", r.get("code") != 0, r.get("message"))
r = call("POST", "/api/user/auth/change-password", new_token,
         {"oldPassword": "wrong", "newPassword": "abc12345"})
check("原密码错误时拒绝", r.get("code") != 0, r.get("message"))

print("\n" + ("全部通过" if not fails else "失败项: " + ", ".join(fails)))
print("TEMP_USER=" + username)
print("TEMP_EMAIL=" + email)
raise SystemExit(bool(fails))
