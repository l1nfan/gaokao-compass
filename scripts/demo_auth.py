"""本地回归脚本的演示账号与模拟邮箱验证码。"""
import os
import re
from uuid import uuid4


def _credentials(role, email, password):
    return {
        "email": os.getenv(f"DEMO_{role}_EMAIL", email),
        "password": os.getenv(f"DEMO_{role}_PASSWORD", password),
    }


STUDENT = _credentials("STUDENT", "stu001@example.com", "654321")
PARENT = _credentials("PARENT", "par001@example.com", "123456")
OTHER_PARENT = _credentials("OTHER_PARENT", "par002@example.com", "123456")
ADMIN = _credentials("ADMIN", "admin@example.com", "admin123")


def temporary_email():
    return f"test-{uuid4().hex}@example.invalid"


def local_mock_enabled():
    return (os.getenv("SPRING_PROFILES_ACTIVE") == "local"
            and os.getenv("CAPTCHA_MOCK", "").lower() == "true"
            and os.getenv("MAIL_ENABLED", "").lower() == "false")


def mock_email_code(call, email, scene):
    """只向本地测试专用地址请求验证码，拒绝真实发信模式。"""
    if not local_mock_enabled():
        raise SystemExit("请在本机测试进程和用户服务设置 SPRING_PROFILES_ACTIVE=local、"
                         "CAPTCHA_MOCK=true、MAIL_ENABLED=false")
    if not re.fullmatch(r"test-[a-f0-9]{32}@example\.invalid", email):
        raise ValueError("只能向临时测试邮箱请求验证码")
    result = call("POST", "/api/user/auth/email-code", body={"email": email, "scene": scene})
    data = result.get("data") or {}
    if result.get("code") != 0 or data.get("mock") is not True or not data.get("code"):
        raise SystemExit(f"无法获取本地模拟验证码，请检查用户服务配置。{result.get('message', '')}")
    return data["code"]


def register_student(call, email, password):
    code = mock_email_code(call, email, "REGISTER")
    return call("POST", "/api/user/auth/register",
                body={"email": email, "code": code, "password": password, "role": "STUDENT"})
