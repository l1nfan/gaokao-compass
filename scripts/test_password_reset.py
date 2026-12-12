# -*- coding: utf-8 -*-
"""在本机用模拟邮箱验证码验证注册、改名、找回密码与登录。"""
import json
import urllib.request

from demo_auth import mock_email_code, register_student, temporary_email

BASE = "http://127.0.0.1:8080"
opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
EMAIL = temporary_email()


def call(method, path, body=None, token=None):
    req = urllib.request.Request(BASE + path,
                                 data=json.dumps(body).encode("utf-8") if body is not None else None,
                                 method=method)
    req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    try:
        with opener.open(req, timeout=60) as resp:
            return json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        return {"code": e.code, "message": e.read().decode("utf-8")[:300]}


fails = []


def check(name, cond, detail=""):
    print(("  PASS  " if cond else "  FAIL  ") + name + ("  " + detail if detail else ""))
    if not cond:
        fails.append(name)


print(f"=== 1. 邮箱注册（{EMAIL}） ===")
r = register_student(call, EMAIL, "Init123456")
user = r.get("data") or {}
check("邮箱注册成功，自动生成独立用户名",
      r.get("code") == 0 and user.get("email") == EMAIL and user.get("username") and "@" not in user["username"],
      r.get("message") or "")
if fails:
    raise SystemExit(1)

r = call("POST", "/api/user/auth/login", {"email": EMAIL.upper(), "password": "Init123456"})
check("初始密码可登录", r.get("code") == 0, r.get("message") or "")
if fails:
    raise SystemExit(1)

token = r["data"]["token"]
new_name = f"新考生_{EMAIL[5:15]}"
r = call("POST", "/api/user/auth/change-username", {"username": new_name}, token)
check("考生能修改用户名", r.get("code") == 0, r.get("message") or "")
r = call("GET", "/api/user/auth/me", token=token)
me = r.get("data") or {}
check("原会话能看到新用户名，邮箱、ID 和档案不变",
      me.get("username") == new_name and me.get("email") == EMAIL
      and me.get("id") == user["id"] and me.get("profile") == user.get("profile"))
r = call("POST", "/api/user/auth/login", {"username": new_name, "password": "Init123456"})
check("不能使用展示名登录", r.get("code") == 400)
call("POST", "/api/user/auth/logout", token=token)

print("\n=== 2. 获取找回密码验证码 ===")
code = mock_email_code(call, EMAIL, "RESET")
check("邮箱收到六位模拟验证码", len(code) == 6 and code.isdigit())

print("\n=== 3. 重置密码 ===")
wrong_code = "000000" if code != "000000" else "111111"
r = call("POST", "/api/user/auth/reset-password",
         {"email": EMAIL, "code": wrong_code, "newPassword": "Api123456"})
check("错误验证码被拒绝", r.get("code") != 0, f"message={r.get('message')}")
r = call("POST", "/api/user/auth/reset-password",
         {"email": EMAIL, "code": code, "newPassword": "Api123456"})
check("正确验证码重置成功", r.get("code") == 0, r.get("message") or "")

print("\n=== 4. 新旧密码验证 ===")
r = call("POST", "/api/user/auth/login", {"email": EMAIL, "password": "Init123456"})
check("旧密码已失效", r.get("code") != 0, f"message={r.get('message')}")
r = call("POST", "/api/user/auth/login", {"email": EMAIL, "password": "Api123456"})
check("新密码可登录", r.get("code") == 0, r.get("message") or "")
if r.get("code") == 0:
    check("改密后用户名不变", r["data"]["user"]["username"] == new_name)
    call("POST", "/api/user/auth/logout", token=r["data"]["token"])

print("\n=== 5. 边界情况 ===")
r = call("POST", "/api/user/auth/email-code", {"email": temporary_email(), "scene": "RESET"})
check("未注册邮箱获取找回验证码被拒绝", r.get("code") != 0, f"message={r.get('message')}")
r = call("POST", "/api/user/auth/reset-password",
         {"email": EMAIL, "code": code, "newPassword": "Other123456"})
check("验证码使用后不可重复使用", r.get("code") != 0, f"message={r.get('message')}")

print("\n" + ("全部通过" if not fails else "失败项: " + ", ".join(fails)))
raise SystemExit(bool(fails))
