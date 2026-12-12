# -*- coding: utf-8 -*-
"""本轮“系统巡检修复”验收脚本：鉴权加固、分页/错误语义、排序、回测权限、科类映射、配置生效、西藏降级等。

只读为主；仅在“参数配置生效”一节临时修改 sys_config 并在断言后恢复。
"""
import json
import time
import urllib.error
import urllib.parse
import urllib.request

from demo_auth import ADMIN, PARENT, STUDENT

BASE = "http://127.0.0.1:8080"
opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
fails = []


def call(method, path, token=None, body=None, headers=None, timeout=60):
    url = BASE + path
    data = json.dumps(body).encode("utf-8") if body is not None else None
    req = urllib.request.Request(url, data=data, method=method)
    req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    for k, v in (headers or {}).items():
        req.add_header(k, v)
    t0 = time.time()
    try:
        with opener.open(req, timeout=timeout) as resp:
            return {"http": resp.status, "body": json.loads(resp.read().decode("utf-8")), "cost": time.time() - t0}
    except urllib.error.HTTPError as e:
        raw = e.read().decode("utf-8", "replace")
        try:
            payload = json.loads(raw)
        except Exception:
            payload = raw[:300]
        return {"http": e.code, "body": payload, "cost": time.time() - t0}


def q(**kw):
    return "?" + urllib.parse.urlencode({k: v for k, v in kw.items() if v is not None})


def check(name, cond, detail=""):
    print(("  PASS  " if cond else "  FAIL  ") + name + ("  " + str(detail) if detail else ""))
    if not cond:
        fails.append(name)


def code(r):
    return r["body"].get("code") if isinstance(r["body"], dict) else None


def message(r):
    return r["body"].get("message") if isinstance(r["body"], dict) else str(r["body"])[:120]


def data(r):
    body = r["body"]
    return body.get("data") if isinstance(body, dict) else None


def login(credentials):
    r = call("POST", "/api/user/auth/login", body=credentials)
    return data(r)["token"] if code(r) == 0 else None


stu = login(STUDENT)
par = login(PARENT)
admin = login(ADMIN)
print("token:", bool(stu), bool(par), bool(admin))

print("\n=== A. 服务直连鉴权加固 ===")
# 不带内部令牌直连 data-service（8082），即使伪造管理员身份头也必须 401
req = urllib.request.Request("http://127.0.0.1:8082/api/data/admin/stats")
req.add_header("X-User-Id", "1")
req.add_header("X-User-Role", "ADMIN")
try:
    with opener.open(req, timeout=20) as resp:
        direct_status = resp.status
        direct_body = resp.read().decode("utf-8")
except urllib.error.HTTPError as e:
    direct_status = e.code
    direct_body = e.read().decode("utf-8")
check("直连服务端口 + 伪造身份头被拒绝", direct_status == 401, f"HTTP {direct_status} {direct_body[:80]}")
# 网关仍然正常：学生 token + 伪造角色头，实际角色仍为学生
r = call("GET", "/api/data/university/page?page=1&size=1", stu, headers={"X-User-Role": "ADMIN", "X-User-Id": "1"})
check("经网关请求正常", r["http"] == 200 and code(r) == 0)
r = call("GET", "/api/data/admin/stats", stu, headers={"X-User-Role": "ADMIN", "X-User-Id": "1"})
check("经网关伪造管理员头无效", code(r) != 0, f"code={code(r)} msg={message(r)}")
# 服务健康检查仍可直接访问
try:
    with opener.open(urllib.request.Request("http://127.0.0.1:8082/api/data/ping"), timeout=10) as resp:
        check("服务 ping 探活可用", resp.status == 200)
except urllib.error.HTTPError as e:
    check("服务 ping 探活可用", False, f"HTTP {e.code}")

print("\n=== B. 分页边界与深分页 ===")
for path, label in [
    ("/api/data/major/page?page=0&size=20", "专业 page=0"),
    ("/api/data/score/page?page=-1&size=20", "录取 page=-1"),
    ("/api/data/ranking/page" + q(province="广东", examYear=2025, category="物理类", page=0, size=20), "一分一段 page=0"),
    ("/api/data/major/plans" + q(majorName="计算机科学与技术", page=0, size=20), "专业明细 page=0"),
]:
    r = call("GET", path, stu)
    check(label + " 不再报 SQL 错误", code(r) == 0, f"HTTP {r['http']} code={code(r)} msg={message(r)[:80]}")
r = call("GET", "/api/data/major/page?page=50000&size=100", stu)
check("超大页码被限制且响应正常", code(r) == 0 and r["cost"] < 2.0, f"{r['cost']:.2f}s")
r = call("GET", "/api/data/score/page?page=50000&size=100", stu, timeout=30)
check("录取深分页被限制且 < 2s", code(r) == 0 and r["cost"] < 2.0, f"{r['cost']:.2f}s page={data(r) and data(r).get('page')}")

print("\n=== C. 错误语义与信息脱敏 ===")
r = call("GET", "/api/data/university/1/scores", stu)
check("缺少参数返回友好 400", code(r) == 400 and "缺少必要参数" in message(r), f"code={code(r)} msg={message(r)[:80]}")
r = call("GET", "/api/data/university/abc", stu)
check("参数类型错误返回友好 400", code(r) == 400 and "参数格式错误" in message(r), f"code={code(r)} msg={message(r)[:80]}")
r = call("GET", "/api/user/auth/email-code")
check("错误请求方法返回 405 提示", code(r) == 405, f"code={code(r)} msg={message(r)[:80]}")
r = call("POST", "/api/user/auth/register", body={"email": "invalid", "password": "123", "code": "000000"})
check("参数校验错误提示友好且不泄露类名", code(r) == 400 and "参数校验失败" in message(r)
      and "MethodArgumentNotValid" not in message(r), f"code={code(r)} msg={message(r)[:100]}")
for secret in ("SQLSyntaxErrorException", "com.linfan", "RuntimeException"):
    r = call("GET", "/api/data/major/page?page=0&size=20", stu)
    if secret in message(r):
        check(f"异常响应不包含 {secret}", False, message(r)[:100])

print("\n=== D. 院校默认排序 ===")
r = call("GET", "/api/data/university/page?sortBy=rank&page=1&size=10", stu)
recs = (data(r) or {}).get("records") or []
check("综合排名默认前 10 均为有排名院校", len(recs) == 10 and all(x.get("rankNo") is not None for x in recs),
      [(x.get("schoolName"), x.get("rankNo")) for x in recs[:3]])
check("排名按升序排列", all((recs[i].get("rankNo") or 99999) <= (recs[i + 1].get("rankNo") or 99999)
                        for i in range(len(recs) - 1)))

print("\n=== E. 回测接口权限与限流 ===")
r = call("GET", "/api/recommend/evaluate/backtest" + q(province="广东", category="物理类", targetYear=2025, sampleSize=10), stu)
check("学生不能调用回测", code(r) != 0 and "仅管理员" in message(r), f"msg={message(r)[:80]}")
r = call("GET", "/api/recommend/evaluate/backtest" + q(province="广东", category="物理类", targetYear=2025, sampleSize=9999), admin, timeout=120)
check("管理员可回测且样本量被限制", code(r) == 0 and (data(r) or {}).get("sampledTargets", 0) <= 500,
      f"code={code(r)} sampled={(data(r) or {}).get('sampledTargets')} cost={r['cost']:.2f}s")

print("\n=== F. 新高考过渡省份科类映射 ===")
r = call("POST", "/api/recommend/recommendation", stu,
         {"province": "河南", "category": "物理类", "examYear": 2025, "score": 600, "limitPerLayer": 3}, timeout=120)
d = data(r) or {}
check("河南 2025 物理类可推荐（旧理科映射）", code(r) == 0 and (d.get("matchedCount") or 0) > 0,
      f"code={code(r)} msg={message(r)[:120]} matched={d.get('matchedCount')}")
check("推荐结果带映射提示", bool(d.get("historyMappingNote")), d.get("historyMappingNote"))
r = call("POST", "/api/recommend/recommendation", stu,
         {"province": "广东", "category": "物理类", "examYear": 2025, "score": 600, "limitPerLayer": 3})
check("广东物理类不出现映射提示", not (data(r) or {}).get("historyMappingNote"))
# 概率：取河南 2025 物理类推荐的第一条做概率评估（历史门槛来自旧理科）
if d.get("layers"):
    items = []
    for key in ("chong", "wen", "bao"):
        items.extend((d["layers"][key] or {}).get("items") or [])
    if items:
        it = items[0]
        r = call("POST", "/api/recommend/probability", stu,
                 {"province": "河南", "category": "物理类", "examYear": 2025, "score": 600,
                  "schoolName": it["schoolName"], "majorName": it["majorName"]})
        p = data(r) or {}
        check("河南 2025 物理类概率可评估", code(r) == 0 and p.get("available") is True,
              f"code={code(r)} reason={p.get('reason') or message(r)[:100]}")
        check("概率结果带映射提示", bool(p.get("historyMappingNote")), p.get("historyMappingNote"))
# 管理后台趋势：河南物理类应合并 2022~2025
r = call("GET", "/api/data/admin/trend" + q(province="河南", category="物理类"), admin)
d = data(r) or {}
check("河南物理类趋势年份补齐 4 年", code(r) == 0 and len(d.get("years") or []) == 4,
      [y.get("examYear") for y in d.get("years") or []])
check("趋势结果带映射提示", bool(d.get("historyMappingNote")))

print("\n=== G. 西藏降级提示 ===")
r = call("POST", "/api/recommend/recommendation", stu,
         {"province": "西藏", "category": "理科", "examYear": 2025, "score": 600, "limitPerLayer": 3})
check("西藏推荐给出明确提示", code(r) != 0 and "一分一段" in message(r), f"msg={message(r)[:120]}")
r = call("POST", "/api/recommend/probability", stu,
         {"province": "西藏", "category": "理科", "examYear": 2025, "score": 600,
          "schoolName": "西藏大学", "majorName": "计算机科学与技术"})
check("西藏概率给出明确提示", code(r) != 0 and "一分一段" in message(r), f"msg={message(r)[:120]}")

print("\n=== H. 一分一段清洗结果（如清洗已执行） ===")
try:
    import pymysql
    pw = ""
    for line in open(r"D:\Dev\FYP\fyp-server\.env", encoding="utf-8-sig"):
        line = line.strip()
        if line.startswith("MYSQL_PASSWORD="):
            pw = line.split("=", 1)[1].strip().strip('"').strip("'")
    conn = pymysql.connect(host="127.0.0.1", port=3306, user="root", password=pw,
                           database="gaokao", charset="utf8mb4")
    cur = conn.cursor()
    cur.execute("""SELECT COUNT(*) FROM (SELECT province, exam_year, category, IFNULL(batch,''), score_value,
                          COUNT(*) c FROM score_ranking GROUP BY province, exam_year, category, IFNULL(batch,''), score_value
                          HAVING c > 1) t""")
    dup = cur.fetchone()[0]
    cur.execute("""SELECT COUNT(*) FROM (SELECT province, cumulative_count,
                          LAG(cumulative_count) OVER (PARTITION BY province, exam_year, category, IFNULL(batch,'')
                                                      ORDER BY score_value) prev
                          FROM score_ranking WHERE cumulative_count IS NOT NULL AND score_value IS NOT NULL) t
                   WHERE prev IS NOT NULL AND cumulative_count > prev""")
    inv = cur.fetchone()[0]
    cur.close(); conn.close()
    check("一分一段重复键 = 0", dup == 0, f"duplicates={dup}")
    check("一分一段累计倒挂 = 0", inv == 0, f"inversions={inv}")
except Exception as e:
    print("  SKIP  数据库检查失败:", e)
r = call("GET", "/api/data/ranking/score-to-rank" + q(province="上海", examYear=2022, category="综合", score=280), stu)
d = data(r) or {}
check("上海 2022 280 分位次取主序列累计 44839", code(r) == 0 and d.get("cumulativeCount") == 44839,
      f"cumulative={d.get('cumulativeCount')}")

print("\n=== I. 管理参数配置真正生效 ===")
r = call("GET", "/api/data/admin/configs", admin)
configs = data(r) or []
original = {c["configKey"]: c["configValue"] for c in configs}
try:
    r = call("PUT", "/api/data/admin/configs", admin, body=[
        {"configKey": "probability.threshold.bao", "configValue": "1.0"},
        {"configKey": "probability.threshold.wen", "configValue": "0.99"}
    ])
    check("管理员可更新概率阈值", code(r) == 0, message(r)[:80])
    # 模型配置缓存 30 秒，等待刷新后检查：阈值极高时所有概率都应归入“冲”
    print("      等待 31s 让模型配置缓存刷新...")
    time.sleep(31)
    r = call("POST", "/api/recommend/probability", stu,
             {"province": "广东", "category": "物理类", "examYear": 2025, "score": 600,
              "schoolName": "深圳大学", "majorName": "计算机科学与技术"})
    p = data(r) or {}
    check("配置生效：阈值调高后分档变为冲", code(r) == 0 and p.get("available") is True and p.get("bucket") == "冲",
          f"bucket={p.get('bucket')} probability={p.get('probability')}")
finally:
    restore = [{"configKey": k, "configValue": original[k]} for k in
               ("probability.threshold.bao", "probability.threshold.wen") if k in original]
    if restore:
        call("PUT", "/api/data/admin/configs", admin, body=restore)
        print("      已恢复原始阈值配置")

print("\n" + ("全部通过" if not fails else "失败项: " + ", ".join(fails)))
