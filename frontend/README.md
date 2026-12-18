# CashFlow Galaxy Frontend（Vue3）

现金流平台前端源码，已并入Java单体仓库。开发环境通过Vite代理访问`http://127.0.0.1:9520`，生产构建产物由Spring Boot托管。

## 启动前端开发服务

```bash
npm install
npm run dev
```

默认地址为`http://127.0.0.1:5173/`，可通过`VITE_API_TARGET`覆盖后端地址。

## 生产构建

```bash
npm run build
```

构建产物位于`dist/`。Maven打包时会自动将该目录复制到Spring Boot静态资源目录，最终可直接通过`http://127.0.0.1:9520/`访问。

## 目录说明

- `src/views`：总览、现金流、应收应付、监控追溯等页面。
- `src/components`：业务面板与整体布局。
- `src/data`：导航和功能清单映射。
- `public/assets`：前端静态资源；演示环境不使用真实企业标识。
