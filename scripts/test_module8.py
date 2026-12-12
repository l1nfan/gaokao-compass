# -*- coding: utf-8 -*-
"""任务8：志愿智能推荐接口验证脚本（考生档案 + 偏好 + 概率内核 -> 冲稳保分层）。"""
import json
import os
import urllib.parse
import urllib.request

from demo_auth import STUDENT

BASE = os.getenv("BASE_URL", "http://127.0.0.1:8080").rstrip("/")
opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))


def call(method, path, token=None, body=None):
    url = BASE + path
    data = json.dumps(body).encode("utf-8") if body is not None else None
    req = urllib.request.Request(url, data=data, method=method)
    req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    try:
        with opener.open(req, timeout=120) as resp:
            return json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        return {"code": e.code, "message": e.read().decode("utf-8")[:300]}


fails = []


def check(name, cond, detail=""):
    print(("  PASS  " if cond else "  FAIL  ") + name + ("  " + detail if detail else ""))
    if not cond:
        fails.append(name)


print("=== 登录 ===")
r = call("POST", "/api/user/auth/login", body=STUDENT)
if r.get("code") != 0:
    raise SystemExit("请检查独立测试库的考生账号")
token = r["data"]["token"]
print("  token 长度", len(token))

print("\n=== 模块8 考生档案联动 ===")
r = call("PUT", "/api/user/profile", token, {"realName": "测试考生", "province": "广东", "examYear": 2025,
                                          "category": "物理类", "subjectChoice": "物理+化学+生物",
                                          "score": 600, "rankNo": 26988, "targetBatch": "本科批"})
check("保存考试档案", r.get("code") == 0, r.get("message"))
r = call("POST", "/api/recommend/recommendation", token, {"usePreferences": False})
rec = r["data"] if r.get("code") == 0 else None
check("从考生档案读取并生成推荐", rec is not None and rec["candidate"].get("fromProfile") is True,
      r.get("message") or f"考生位次={rec['candidate']['rank']}")
if rec:
    check("档案分数换算位次正确", rec["candidate"]["rank"] == 26988, f"rank={rec['candidate']['rank']}")
    total = sum(rec["layers"][k]["count"] for k in ("chong", "wen", "bao"))
    check("返回冲稳保三层推荐", total > 0,
          f"冲={rec['layers']['chong']['count']} 稳={rec['layers']['wen']['count']} 保={rec['layers']['bao']['count']}"
          f"，候选池={rec['candidatePool']}，命中={rec['matchedCount']}")

print("\n=== 模块8 偏好过滤 ===")
body = {"province": "广东", "category": "物理类", "examYear": 2025, "score": 600,
        "majorKeyword": "计算机", "limitPerLayer": 5, "usePreferences": False}
r = call("POST", "/api/recommend/recommendation", token, body)
rec = r["data"] if r.get("code") == 0 else None
all_items = []
if rec:
    for key in ("chong", "wen", "bao"):
        all_items.extend(rec["layers"][key]["items"])
check("专业关键字过滤(计算机)", rec is not None and len(all_items) > 0
      and all("计算机" in x["majorName"] for x in all_items), f"共 {len(all_items)} 条")
if all_items:
    x = all_items[0]
    print(f"      示例：{x['schoolName']} {x['majorName']} {x['batch']} | 概率={x['probabilityPercent']}% "
          f"分档={x['bucket']} | 基准{x['baseYear']}年 {x['baseMinScore']}分/{x['baseMinRank']}位")
    check("推荐项含完整字段", all(k in x for k in ("schoolName", "majorName", "probability", "bucket",
                                                  "predictedRank", "baseMinRank", "schoolProvince")))

r = call("POST", "/api/recommend/recommendation", token,
         {**body, "is985": 1, "limitPerLayer": 10})
rec = r["data"] if r.get("code") == 0 else None
items = [x for k in ("chong", "wen", "bao") for x in (rec["layers"][k]["items"] if rec else [])]
check("985 过滤", rec is not None and len(items) > 0 and all(x["is985"] == 1 for x in items),
      f"{len(items)} 条")

r = call("POST", "/api/recommend/recommendation", token,
         {**body, "schoolProvince": "广东", "limitPerLayer": 10})
rec = r["data"] if r.get("code") == 0 else None
items = [x for k in ("chong", "wen", "bao") for x in (rec["layers"][k]["items"] if rec else [])]
check("地域偏好过滤(院校在广东)", rec is not None and len(items) > 0
      and all(x["schoolProvince"] == "广东" for x in items), f"{len(items)} 条")

r = call("POST", "/api/recommend/recommendation", token, {**body, "batch": "本科批", "limitPerLayer": 3})
rec = r["data"] if r.get("code") == 0 else None
counts = [rec["layers"][k]["count"] for k in ("chong", "wen", "bao")] if rec else []
check("每档数量限制生效", rec is not None and all(c <= 3 for c in counts), f"{counts}")

r = call("POST", "/api/recommend/recommendation", token, {**body, "majorKeyword": "不存在的专业xyz"})
check("无匹配时给出友好提示", r.get("code") != 0, f"message={r.get('message')}")

r = call("POST", "/api/recommend/recommendation", token, {**body, "excludeSpecial": True})
check("排除高收费项目可用", r.get("code") == 0, f"matched={r['data']['matchedCount'] if r.get('code') == 0 else r.get('message')}")

print("\n=== 当年计划优先及受限项目 ===")
# 2022 和 2023 有深圳大学软件工程录取数据，但 2025 广东物理类计划没有同名项目。
r = call("POST", "/api/recommend/recommendation", token, {
    **body, "majorKeyword": "软件工程", "schoolKeyword": "深圳大学", "batch": "本科批"
})
check("已有目标年计划时不从历史补入缺失专业", r.get("code") != 0 and "没有符合条件" in (r.get("message") or ""), r.get("message"))

r = call("POST", "/api/recommend/recommendation", token, {
    **body, "majorKeyword": "网络空间安全", "schoolKeyword": "广东技术师范大学",
    "batch": "本科批", "limitPerLayer": 10
})
rec = r["data"] if r.get("code") == 0 else None
items = [x for k in ("chong", "wen", "bao") for x in (rec["layers"][k]["items"] if rec else [])]
pending = rec["layers"]["pending"]["items"] if rec else []
check("民族班不进入普通冲稳保", bool(items) and not any("230" in (i.get("majorGroup") or "") for i in items)
      and any(i.get("enrollType") == "民族班" and i.get("eligibility") == "UNKNOWN" for i in pending))

print("\n=== 选科要求提示 ===")
r = call("POST", "/api/recommend/recommendation", token, {
    "province": "广东", "category": "物理类", "examYear": 2025, "score": 600, "usePreferences": False,
    "majorKeyword": "数学类", "schoolKeyword": "北京大学", "batch": "本科批",
    "subjectRequirement": "首选物理，再选不限", "limitPerLayer": 6
})
msg = r.get("message") or ""
check("选科要求不一致时提示实际要求", r.get("code") != 0 and "再选化学" in msg and "不一致" in msg, msg)
r = call("POST", "/api/recommend/recommendation", token, {
    "province": "广东", "category": "物理类", "examYear": 2025, "score": 600, "usePreferences": False,
    "majorKeyword": "数学类", "schoolKeyword": "北京大学", "batch": "本科批",
    "subjectRequirement": "首选物理，再选化学", "limitPerLayer": 6
})
check("选科要求与实际要求一致时可命中", r.get("code") == 0, r.get("message"))

r = call("POST", "/api/recommend/recommendation", token, {
    **body, "majorKeyword": "数学类", "schoolKeyword": "北京大学", "batch": "本科批",
    "subjectChoice": "物理+生物+地理"
})
check("缺少化学时自动排除冲突项目", r.get("code") != 0 and "选科" in (r.get("message") or ""), r.get("message"))

print("\n=== 鉴权 ===")
r = call("POST", "/api/recommend/recommendation", None, body)
check("游客可只读生成推荐（fromProfile=False）",
      r.get("code") == 0 and r.get("data", {}).get("candidate", {}).get("fromProfile") is False,
      f"code={r.get('code')}")

print("\n" + ("全部通过" if not fails else "失败项: " + ", ".join(fails)))
raise SystemExit(1 if fails else 0)
