"""经网关核对四个业务服务、数据实例分流和 Redis 会话注销。仅使用指定测试用户。"""
import argparse
from collections import Counter
import json
import os
import urllib.error
import urllib.request

from demo_auth import STUDENT


def check(base, instances, requests):
    opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
    token = None

    def api(path, body=None):
        req = urllib.request.Request(base.rstrip("/") + "/api/" + path,
                                     data=json.dumps(body).encode() if body is not None else None)
        if token:
            req.add_header("Authorization", "Bearer " + token)
        if body is not None:
            req.add_header("Content-Type", "application/json")
        with opener.open(req, timeout=15) as response:
            obj = json.load(response)
        if obj.get("code") != 0:
            raise RuntimeError(f"{path} 请求失败，{obj.get('message')}")
        return obj["data"]

    token = api("user/auth/login", STUDENT)["token"]
    try:
        for service in ("user", "analysis", "recommend"):
            ping = api(service + "/ping")
            if ping.get("status") != "UP" or ping.get("service") != service + "-service":
                raise RuntimeError(f"{service} 探针异常")
        hits = Counter()
        for _ in range(requests):
            ping = api("data/ping")
            if ping.get("status") != "UP" or ping.get("service") != "data-service":
                raise RuntimeError("数据服务探针异常")
            hits[ping["port"]] += 1
        print("数据服务各端口的请求次数", dict(hits))
        if len(hits) != instances:
            raise RuntimeError(f"期望 {instances} 个不同端口，实际命中 {len(hits)} 个")
    finally:
        api("user/auth/logout", {})
    try:
        api("user/auth/me")
    except urllib.error.HTTPError as error:
        if error.code != 401:
            raise
    else:
        raise RuntimeError("注销后原会话仍可访问")
    print("网关路由、分流和会话注销检查通过")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base", default=os.getenv("BASE_URL", "http://127.0.0.1:8080"))
    parser.add_argument("--instances", type=int, default=2, help="同机使用不同端口的数据服务数量")
    parser.add_argument("--requests", type=int, default=10)
    args = parser.parse_args()
    if args.requests < args.instances or args.instances < 1:
        parser.error("期望实例数必须为正且不超过请求次数")
    check(args.base, args.instances, args.requests)
