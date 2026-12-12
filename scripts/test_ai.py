# -*- coding: utf-8 -*-
"""AI 志愿助手验收脚本。

前置：
1. recommend-service 已配置 DEEPSEEK_API_KEY 并重启；
2. 网关 8080、服务 8081~8083 已启动；
3. 演示考生账号见 demo_auth.py，演示方案 32。

未配置 Key 时脚本会提示跳过，不影响原有测试套件。
"""
import json
import sys
import urllib.error
import urllib.request

from demo_auth import STUDENT

sys.stdout.reconfigure(encoding="utf-8")
BASE = "http://127.0.0.1:8080"
opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))


def call(method, path, token=None, body=None, timeout=120):
    req = urllib.request.Request(BASE + path,
                                 data=json.dumps(body).encode() if body is not None else None,
                                 method=method)
    req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    try:
        with opener.open(req, timeout=timeout) as resp:
            return resp.status, json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        return e.code, json.loads(e.read().decode("utf-8") or "{}")


status, result = call("GET", "/api/recommend/ai/status")
if status != 200 or result.get("code") != 0:
    print("FAIL status", status, result)
    sys.exit(1)
ai = result["data"]
print("AI status:", ai)
if not ai.get("enabled"):
    print("SKIP: AI 未配置（在 fyp-server/.env 设置 DEEPSEEK_API_KEY 后重启 recommend-service）")
    sys.exit(0)

login_status, login = call("POST", "/api/user/auth/login",
                           body=STUDENT)
if login_status != 200 or login.get("code") != 0:
    print("FAIL login", login_status, login)
    sys.exit(1)
token = login["data"]["token"]

current = {
    "province": "广东", "category": "物理类", "examYear": 2025, "score": 600,
    "limitPerLayer": 6, "excludeSpecial": True
}
ok = True


def check(name, condition, detail=""):
    global ok
    print(("  PASS  " if condition else "  FAIL  ") + name + (("  " + str(detail)) if detail else ""))
    if not condition:
        ok = False


print("\n=== AI 条件解析 ===")
s, r = call("POST", "/api/recommend/ai/intent", body={
    "text": "广东物理类600分，位次3万左右，想学计算机，优先省内，冲稳保各6个，不要中外合作",
    "current": current
})
data = r.get("data") or {}
conditions = data.get("conditions") or {}
check("接口成功", s == 200 and r.get("code") == 0, r.get("message"))
check("省份解析", conditions.get("province") == "广东", conditions.get("province"))
check("专业解析", bool(conditions.get("majorKeyword")), conditions.get("majorKeyword"))
check("返回确认信息", bool(data.get("recognized")), data.get("recognized"))

print("\n=== AI 推荐解读 ===")
s, r = call("POST", "/api/recommend/ai/explain", body=current)
data = r.get("data") or {}
check("接口成功", s == 200 and r.get("code") == 0, r.get("message"))
check("有总结", bool(data.get("summary")))
check("有分档解读", isinstance(data.get("layerInsights"), list) and len(data["layerInsights"]) > 0)
check("有免责声明", "不保证" in str(data.get("disclaimer") or ""))

print("\n=== AI 方案体检 ===")
s, r = call("POST", "/api/recommend/ai/plan-audit/32", token=token)
data = r.get("data") or {}
check("接口成功", s == 200 and r.get("code") == 0, r.get("message"))
check("有总体判断", bool(data.get("summary")))
check("有问题列表", isinstance(data.get("findings"), list) and len(data["findings"]) > 0)
s, r = call("POST", "/api/recommend/ai/plan-audit/32")
check("未登录不能体检", s == 401 or r.get("code") == 401, f"{s} {r.get('message')}")

print("\n全部通过" if ok else "\n存在失败项")
sys.exit(0 if ok else 1)
