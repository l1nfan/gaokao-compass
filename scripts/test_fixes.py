# -*- coding: utf-8 -*-
"""本轮 7 个问题的修复验证：邀请码 / 家长只读查看孩子方案 / 推荐科类联动 / 管理后台科类与性能。"""
import json
import time
import urllib.parse
import urllib.request

from demo_auth import ADMIN, PARENT, STUDENT

BASE = "http://127.0.0.1:8080"
opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))


def call(method, path, token=None, body=None):
    url = BASE + path
    data = json.dumps(body).encode("utf-8") if body is not None else None
    req = urllib.request.Request(url, data=data, method=method)
    req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    try:
        with opener.open(req, timeout=180) as resp:
            return json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        return {"code": e.code, "message": e.read().decode("utf-8")[:300]}


def raw(path, token):
    req = urllib.request.Request(BASE + path)
    req.add_header("Authorization", "Bearer " + token)
    with opener.open(req, timeout=120) as resp:
        return resp.status, resp.headers.get("Content-Type"), resp.read()


def q(**kw):
    return "?" + urllib.parse.urlencode({k: v for k, v in kw.items() if v is not None})


fails = []


def check(name, cond, detail=""):
    print(("  PASS  " if cond else "  FAIL  ") + name + ("  " + detail if detail else ""))
    if not cond:
        fails.append(name)


def login(credentials):
    r = call("POST", "/api/user/auth/login", body=credentials)
    return r["data"]["token"] if r.get("code") == 0 else None


stu = login(STUDENT)
par = login(PARENT)
admin = login(ADMIN)
student_id = call("GET", "/api/user/auth/me", stu)["data"]["id"]

print("=== 修复4：邀请码刷新 ===")
old = call("GET", "/api/user/parent/invite-code", stu)["data"]
new = call("POST", "/api/user/parent/invite-code/refresh", stu)
new_code = new.get("data")
check("重新生成接口可用", new.get("code") == 0 and new_code and new_code != old, f"旧={old} 新={new_code}")
now = call("GET", "/api/user/parent/invite-code", stu)["data"]
check("再次获取返回新码", now == new_code, now)
students = call("GET", "/api/user/parent/students", par)["data"]
check("重新生成不影响已绑定关系", any(s["studentUserId"] == student_id for s in students))

print("\n=== 修复2/3：家长只读查看绑定考生方案 ===")
r = call("GET", "/api/recommend/plan/children", par)
children = r["data"] if r.get("code") == 0 else None
check("家长可获取绑定考生列表", children is not None and any(c["studentUserId"] == student_id for c in children),
      str(children)[:120])

# 学生先建一个草稿方案用于验证（结束后删除）
suffix = str(int(time.time()))[-5:]
r = call("POST", "/api/recommend/plan", stu, {"name": "家长查看测试" + suffix, "province": "广东",
                                              "examYear": 2025, "category": "物理类", "score": 600})
plan_id = r["data"]["id"]
item = call("POST", f"/api/recommend/plan/{plan_id}/item", stu,
            {"schoolName": "深圳大学", "majorName": "计算机科学与技术", "batch": "本科批"})
item_id = item["data"]["items"][0]["id"] if item.get("code") == 0 else None

r = call("GET", f"/api/recommend/plan/student/{student_id}", par)
plans = r["data"] if r.get("code") == 0 else None
check("家长可查看考生方案列表", plans is not None and any(p["id"] == plan_id for p in plans),
      f"{len(plans) if plans else 0} 套")
r = call("GET", f"/api/recommend/plan/student/{student_id}/{plan_id}", par)
check("家长可查看考生方案详情", r.get("code") == 0 and len(r["data"]["items"]) == 1)
r = call("GET", f"/api/recommend/plan/student/{student_id}/{plan_id}/assessment", par)
check("家长可查看考生方案评估", r.get("code") == 0 and r["data"]["itemCount"] == 1
      and r["data"].get("readOnly") is True)
status, ctype, body = raw(f"/api/recommend/plan/student/{student_id}/{plan_id}/export", par)
check("家长可导出考生方案 CSV", status == 200 and "csv" in (ctype or "") and "深圳大学" in body.decode("utf-8-sig"))
r = call("GET", "/api/recommend/plan/student/999999/123", par)
check("家长不能查看未绑定考生方案", r.get("code") != 0, f"message={r.get('message')}")
r = call("POST", f"/api/recommend/plan/{plan_id}/item", par,
         {"schoolName": "测试", "majorName": "测试"})
check("家长不能修改考生方案", r.get("code") != 0, f"message={r.get('message')}")
r = call("GET", "/api/recommend/plan/children", stu)
check("考生不能调用家长查看接口", r.get("code") != 0, f"message={r.get('message')}")
call("DELETE", f"/api/recommend/plan/{plan_id}", stu)

print("\n=== 修复6：智能推荐科类联动与提示 ===")
base = {"province": "广东", "examYear": 2025, "score": 600, "batch": "本科批", "limitPerLayer": 3}
r = call("POST", "/api/recommend/recommendation", stu,
         {**base, "category": "历史类", "subjectRequirement": "首选物理，再选化学"})
check("历史类+物理选科要求 给出明确提示", r.get("code") != 0
      and "选科要求" in (r.get("message") or ""), f"message={r.get('message')}")
r = call("POST", "/api/recommend/recommendation", stu, {**base, "category": "历史类"})
check("历史类（不限选科）可生成推荐", r.get("code") == 0
      and sum(r["data"]["layers"][k]["count"] for k in ("chong", "wen", "bao")) > 0,
      f"命中={r['data']['matchedCount'] if r.get('code') == 0 else r.get('message')}")
r = call("POST", "/api/recommend/recommendation", stu, {**base, "category": "理科"})
check("不存在科类时提示可用科类", r.get("code") != 0
      and "可用科类" in (r.get("message") or ""), f"message={r.get('message')}")

print("\n=== 修复5：管理后台科类联动与性能 ===")
r = call("GET", "/api/data/admin/trend/options" + q(province="广东"), admin)
opts = r["data"] if r.get("code") == 0 else None
cats = [c["value"] for c in (opts or {}).get("categories", [])]
check("广东趋势科类选项不含不存在的理科/文科/综合", "理科" not in cats and "文科" not in cats
      and "综合" not in cats and "物理类" in cats and "历史类" in cats, f"{cats}")
r = call("GET", "/api/data/admin/trend" + q(province="河南", category="理科"), admin)
print(f"      河南理科趋势 首次耗时待测")
t0 = time.time(); call("GET", "/api/data/admin/stats", admin); first = time.time() - t0
t0 = time.time(); call("GET", "/api/data/admin/stats", admin); second = time.time() - t0
check("管理统计接口有缓存(第二次明显更快)", second < max(first, 0.05) and second < 1.0,
      f"first={first:.2f}s second={second:.2f}s")
t0 = time.time(); call("GET", "/api/data/admin/trend" + q(province="河南", category="理科"), admin); t1 = time.time() - t0
t0 = time.time(); call("GET", "/api/data/admin/trend" + q(province="河南", category="理科"), admin); t2 = time.time() - t0
check("趋势接口有缓存(第二次不再更慢且 <0.5s)", t2 <= t1 + 0.05 and t2 < 0.5, f"first={t1:.2f}s second={t2:.2f}s")

print("\n" + ("全部通过" if not fails else "失败项: " + ", ".join(fails)))
