# CashFlow Galaxy · 现金流财务感知系统

**把银行流水短信变成可核对的账本，并把收支、账户和合同款项放在同一个工作台。**

`Java 17` · `Spring Boot 3.5` · `MyBatis-Plus` · `MySQL 8` · `Redis` · `Vue 3` · `ECharts`

![现金流趋势分析：按公司、日期和账户筛选，查看资金概览、银行收支和流水](docs/screenshots/cashflow-trend.png)

## 项目做什么

| 模块 | 可演示功能 |
| --- | --- |
| 短信流水 | 维护多套银行短信解析模板，测试提取银行、尾号、方向、金额和余额；接入后按已登记账户入库，未匹配的短信进入事件列表。 |
| 现金流分析 | 按日、周、月、季、年及公司、银行、账户筛选；查看收支明细与期末余额；沿集团、公司、银行和账户层级下钻。 |
| 合同与款项 | 上传文本型合同、预览解析结果并人工确认；查看应收应付、逾期提醒、候选流水与合同款项的关联。 |
| 资金决策 | 计算付款计划、资金缺口和闲置资金；基于合同回款与资金保底要求展示投资现金流压力。 |

<details>
<summary>查看现金流全景图、短信解析和投资风险界面</summary>

**现金流全景图**：按组织和银行查看资金分布，账户可下钻至趋势分析。

![现金流全景图](docs/screenshots/cashflow-galaxy.png)

**短信处理**：模板管理、只读解析测试、异常记录和最近入库流水在同一页。

![短信解析与核对](docs/screenshots/sms-workbench.png)

**投资风险预警**：调整预测窗口和资金保底参数，查看压力周与预计回款偏离。

![投资风险预警](docs/screenshots/investment-risk.png)

</details>

## 实现细节

```mermaid
flowchart LR
    SMS[合成银行短信] --> Parser[RE2/J 多模板解析]
    Rules[模板管理 / 样例测试] --> Parser
    LLM[Ollama 或 SiliconFlow] --> Draft[候选模板校验与本地合成兜底]
    Draft --> Rules
    Parser --> Resolve{账户匹配}
    Resolve -->|待核对| Events[异常事件]
    Resolve -->|匹配成功| Lock[按账户加锁]
    Lock --> DB[(MySQL 流水唯一键 / 合同与款项)]
    DB -->|事务提交后失效| Redis[(Redis 看板缓存)]
    DB --> App[Vue 工作台]
    Redis --> App
```

- **流水不靠缓存去重。** Redis用带过期的`SET NX`串行化同账户写入，Lua只释放当前持有者的锁；MySQL唯一索引兜底幂等。筛选查询使用账户／银行与交易日期的复合索引。
- **看板走旁路缓存。** 摘要和全景按查询缓存；新增流水事务提交后失效相应缓存，重复提交不失效。Redis关闭或不可用时回退到查库和进程内锁。
- **模型不直接写规则库。** 策略工厂适配Ollama或SiliconFlow的Qwen模型；生成规则须通过捕获组和样例校验，失败走本地合成。候选模板仍需人工确认保存。
- **单Jar交付。** Spring Boot托管Vue静态资源与REST API；Spring Security校验管理员身份与服务端会话，写操作校验CSRF令牌。

## 本地运行

需要JDK 17+、Node.js 22、npm、Python 3。Maven由仓库中的Wrapper下载。默认演示使用H2内存库，**不需要MySQL、Redis或模型密钥**。

```bash
python3 scripts/configure-demo-admin.py
npm --prefix frontend ci
npm --prefix frontend run build
./mvnw clean package
java -jar target/cashflow-galaxy-java-1.0.0.jar
```

打开 `http://127.0.0.1:9520`，使用第一步自己设置的账号登录。进入 **现金流分析 → 短信管理 → 短信数据处理**，点击「填入示例 → 测试解析」查看结构化结果；测试不会写库。「接入短信」才会保存到流水。

默认种子包含两条解析模板、四条合成流水；如果当前月份没有种子数据，可在趋势页切换日期范围，或接入一条当前日期的演示短信。README截图来自数据更丰富的独立合成演示库，截图数据不随仓库分发。

### 使用MySQL和Redis演示

需要Docker Compose。先用环境变量设置一个自定义的本地数据库密码，再执行：

```bash
# Compose服务共用这个环境变量；请勿使用真实业务密码。
export CASHFLOW_DEMO_MYSQL_PASSWORD='替换为自己的本地数据库密码'
docker compose up -d --wait
SPRING_PROFILES_ACTIVE=mysql,redis java -jar target/cashflow-galaxy-java-1.0.0.jar
```

初次启动的空库由Flyway建表；如果使用已有数据库，请先核对其迁移版本。前端开发时运行 `npm --prefix frontend run dev`，Vite代理本机9520端口。[模型、OCR与VLM配置说明](docs/model-ocr-vlm-config.md)

## 测试与边界

- `./mvnw test`覆盖短信匹配、合成模板、账户汇总、合同文本解析，以及登录、会话、CSRF和匿名访问限制。
- `SmsWorkflowIntegrationTest`在隔离H2库回放**3家模拟银行、24个注册账户、504条合成流水**，检查解析、异常事件、重复入库与金额汇总。这是可重复的回归，不是生产日均量或准确率测评。
- 演示不接入真实银行或原业务数据库；增量同步按钮仅推进本地演示游标。外部模型默认关闭。PDF文本层提取可离线运行；扫描件识别需要另配VLM，独立HTTP OCR未接入，异步解析任务不跨重启保留。
- 仓库不包含实际账务、合同原件、个人凭据或本机数据库快照；服务默认只绑定回环地址。

## 目录

| 路径 | 内容 |
| --- | --- |
| [`frontend/`](frontend) | Vue工作台、会话、路由和可视化 |
| [`src/main/java/`](src/main/java) | 短信、现金流、合同、缓存与权限 |
| [`src/main/resources/`](src/main/resources) | 配置、Flyway迁移、合成数据定义 |
| [`src/test/java/`](src/test/java) | 解析单元测试与隔离业务回归 |
| [`scripts/`](scripts) · [`docs/`](docs) | 本地运行脚本、截图及服务配置说明 |
