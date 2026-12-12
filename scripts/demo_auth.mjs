// 与 demo_auth.py 共用演示账号环境变量。
function credentials(role, email, password) {
  return {
    email: process.env[`DEMO_${role}_EMAIL`] ?? email,
    password: process.env[`DEMO_${role}_PASSWORD`] ?? password
  }
}

export const STUDENT = credentials('STUDENT', 'stu001@example.com', '654321')
export const PARENT = credentials('PARENT', 'par001@example.com', '123456')
export const OTHER_PARENT = credentials('OTHER_PARENT', 'par002@example.com', '123456')
export const ADMIN = credentials('ADMIN', 'admin@example.com', 'admin123')
