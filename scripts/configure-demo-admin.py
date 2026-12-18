#!/usr/bin/env python3
"""Configure a local CashFlow Galaxy administrator without storing a plaintext password."""
import getpass
import hashlib
import os
from pathlib import Path
import re
import secrets


def main():
    path = Path.home() / '.cashflow-galaxy' / 'auth.properties'
    if path.exists():
        print(f'已存在本机管理员配置：{path}；未改动。')
        return
    username = input('管理员账号 [admin]：').strip() or 'admin'
    if not re.fullmatch(r'[A-Za-z0-9_.-]{3,64}', username):
        raise SystemExit('账号需为3–64位字母、数字、下划线、点或连字符。')
    password = getpass.getpass('设置管理员密码（至少12个字符）：')
    if len(password) < 12 or len(password) > 256:
        raise SystemExit('密码需为12–256个字符。')
    if password != getpass.getpass('再次输入密码：'):
        raise SystemExit('两次密码不一致，未写入配置。')
    salt = secrets.token_bytes(16)
    digest = hashlib.pbkdf2_hmac('sha256', password.encode('utf-8'), salt, 310_000, dklen=32)
    path.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
    with os.fdopen(os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600), 'w', encoding='ascii') as output:
        output.write(f'cashflow.auth.username={username}\ncashflow.auth.password-hash={(salt + digest).hex()}\n')
    print('本机管理员已配置。启动应用后用刚设置的账号和密码登录。')


if __name__ == '__main__':
    main()
