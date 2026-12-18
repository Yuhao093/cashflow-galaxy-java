# OCR、LLM与VLM服务配置说明

本文记录现金流项目中三类智能服务的当前接口、环境变量和后续统一配置方向。

- 已实现：短信候选模板生成与本地规则兜底、合同文本提取、导入确认和单机内存异步任务。配置完成后，合同抽取可通过OpenAI兼容接口尝试VLM。
- 尚未实现：独立HTTP OCR适配、外部Python合同脚本调用、Word或复杂表格深度抽取、任务持久化。OCR配置项可绑定不代表对应能力已启用。
- 外部模型默认关闭。状态接口可检查配置是否齐备；能否调用和识别质量仍需用脱敏样例联调。业务接口需已登录，写入须附带CSRF令牌。

## 1. 统一响应约定

Java接口默认使用如下响应包络，字段为`snake_case`：

```json
{
  "code": 0,
  "message": null,
  "data": {}
}
```

业务错误仍可能返回HTTP 200并在`code`中给出业务码；资源不存在、上传超限等HTTP状态会使用404、413等标准状态码。前端请求封装以`code === 0`判断成功。

## 2. LLM短信模板生成

### 2.1 当前配置

配置前缀为`cashflow.llm`，对应`CashFlowProperties.Llm`。

| Java配置键 | 环境变量 | 兼容的旧Python变量 | 默认值 | 说明 |
|---|---|---|---|---|
| `cashflow.llm.enabled` | `CASHFLOW_LLM_ENABLED` | `LLM_ENABLED` | `false` | Java演示默认关闭外部模型调用；需要联调时显式设为`true` |
| `cashflow.llm.provider` | `CASHFLOW_LLM_PROVIDER` | `LLM_PROVIDER` | `ollama` | 当前支持`ollama`、`siliconflow` |
| `cashflow.llm.ollama-url` | `CASHFLOW_LLM_OLLAMA_URL` | `OLLAMA_URL` | `http://localhost:11434/api/chat` | Ollama聊天接口 |
| `cashflow.llm.ollama-model` | `CASHFLOW_LLM_OLLAMA_MODEL` | `OLLAMA_MODEL` | `qwen2.5:14b` | Ollama默认模型 |
| `cashflow.llm.siliconflow-url` | `CASHFLOW_LLM_SILICONFLOW_URL` | `SILICONFLOW_URL` | `https://api.siliconflow.cn/v1/chat/completions` | OpenAI兼容聊天接口 |
| `cashflow.llm.siliconflow-api-key` | `CASHFLOW_LLM_SILICONFLOW_API_KEY` | `SILICONFLOW_API_KEY` | 空 | SiliconFlow密钥，禁止提交到Git |
| `cashflow.llm.siliconflow-model` | `CASHFLOW_LLM_SILICONFLOW_MODEL` | `SILICONFLOW_MODEL` | `Qwen/Qwen2.5-72B-Instruct` | 默认文本模型 |
| `cashflow.llm.timeout-seconds` | `CASHFLOW_LLM_TIMEOUT_SECONDS` | `LLM_TIMEOUT` | `35` | 连接超时固定3秒，读取超时使用该值 |
| `cashflow.llm.max-tokens` | `CASHFLOW_LLM_MAX_TOKENS` | `TEMPLATE_GEN_MAX_TOKENS` | `768` | 模板生成最大输出Token |

环境变量优先级为：`CASHFLOW_LLM_*`高于旧版`LLM_*`、`OLLAMA_*`、`SILICONFLOW_*`变量。

本地启动示例：

```bash
export CASHFLOW_LLM_ENABLED=true
export CASHFLOW_LLM_PROVIDER=siliconflow
export CASHFLOW_LLM_SILICONFLOW_API_KEY='本地填写，不写入仓库'
export CASHFLOW_LLM_SILICONFLOW_MODEL='Qwen/Qwen2.5-72B-Instruct'
```

使用Ollama时：

```bash
export CASHFLOW_LLM_ENABLED=true
export CASHFLOW_LLM_PROVIDER=ollama
export CASHFLOW_LLM_OLLAMA_URL='http://127.0.0.1:11434/api/chat'
export CASHFLOW_LLM_OLLAMA_MODEL='qwen2.5:14b'
```

### 2.2 业务接口

| 方法与路径 | 用途 |
|---|---|
| `POST /api/v1/sms/templates/generate-regex` | 根据短信样例生成正则模板；LLM失败时降级到本地合成器 |
| `GET /api/v1/sms/templates/models` | 返回当前提供方、默认模型和可用客户端 |
| `GET /api/v1/sms/templates/probe-model?model=` | 探测模型是否可调用；未启用时返回`available=false` |

SiliconFlow请求使用OpenAI兼容的`messages`结构，并携带：

```json
{
  "temperature": 0.1,
  "max_tokens": 768,
  "response_format": { "type": "json_object" }
}
```

Ollama请求使用`stream=false`和`options.num_predict`。模型输出必须能解析为JSON，且正则捕获组数量需要与`groups`长度一致，否则服务会返回错误或走本地降级。

## 3. 合同OCR与文本解析

### 3.1 当前已实现接口

所有接口位于`/api/v1/contracts`下。

| 方法与路径 | 用途 |
|---|---|
| `POST /ocr/recognize` | 同步上传并解析，适合小文件和本地文本PDF |
| `POST /ocr/tasks` | 创建内存异步解析任务，前端轮询任务状态 |
| `GET /ocr/tasks/{taskId}` | 查询任务进度、结果或错误 |
| `POST /ocr/tasks/{taskId}/cancel` | 取消任务；已完成任务的取消请求按终态处理 |
| `POST /import/confirm` | 用户确认解析结果后创建合同和款项 |
| `POST /{contractId}/parse` | 根据已入库合同的`origin_text`重新解析候选款项 |

上传字段与原Vue组件保持一致：

- `file`：文件二进制，字段名必须为`file`。
- `file_category`：文件分类，默认`合同`。
- `mode`：解析模式，当前保留`pdfplumber`、`ocr`、`structure`、`agent`等前端枚举。
- `max_pages`：最大解析页数，可选。

当前Java解析器支持：

- 可复制文本型PDF，基于PDFBox抽取文本。
- TXT、Markdown文本。
- 标题、项目名、甲乙方、收款账号后四位、金额句、金额数字、到期日等轻量规则识别。

当前不支持：

- 扫描件、拍照件、图片型PDF的真正OCR。
- Word/DOCX解析。
- 复杂表格、分期计划、比例付款、账期条款的深度结构化。
- OCR任务重启后恢复；当前任务保存在单机内存中。

扫描件或空文本会在`warning`中明确提示需要人工录入，不会把空结果伪装成OCR成功。

### 3.2 解析结果结构

`recognize`和异步任务成功后的`result`主要包含：

```json
{
  "mode": "pdf-text",
  "mode_requested": "pdfplumber",
  "total_pages": 1,
  "money_sentences": ["合同总金额为人民币12,345.67元..."],
  "amount_candidates": [
    {
      "raw_amount": "12,345.67",
      "amount": 12345.67,
      "sentence": "包含金额的原始句子",
      "remark": "包含金额的原始句子",
      "sentence_index": 0,
      "bill_type": "payable",
      "due_date": "2026-12-31",
      "lifecycle_status": "pending"
    }
  ],
  "contract_info": {
    "title": "合同标题",
    "project_name": "项目名称",
    "party_a": "甲方名称",
    "party_b": "乙方名称",
    "part_b_account": "收款账号后四位",
    "start_date": null,
    "end_date": null
  },
  "full_text": "合同全文",
  "warning": ""
}
```

异步任务外层字段为：

```json
{
  "task_id": "任务ID",
  "status": "queued|running|succeeded|failed|cancelled",
  "progress": 100,
  "message": "解析完成",
  "file_name": "example.pdf",
  "mode": "pdfplumber",
  "created_at": 0,
  "updated_at": 0,
  "result": {}
}
```

`created_at`和`updated_at`使用秒级Unix时间戳，与旧前端轮询逻辑兼容。

### 3.3 本地解析相关旧环境变量

这些变量来自Python版本，当前Java解析器尚未全部读取；列出供后续统一配置时迁移。

| 旧变量 | Python默认值 | 后续Java规划键 | 用途 |
|---|---:|---|---|
| `OCR_DEFAULT_MAX_PAGES` | `12` | `cashflow.ocr.default-max-pages` | 默认最大解析页数 |
| `OCR_DPI` | `170` | `cashflow.ocr.dpi` | 扫描件渲染DPI |
| `OCR_PAGE_CHUNK` | `4` | `cashflow.ocr.page-chunk` | OCR分批页数 |
| `OCR_TASK_MAX_RUNTIME_SEC` | `1800` | `cashflow.ocr.task-timeout-seconds` | 异步任务超时时间 |
| `CONTRACT_SKILL_SCRIPT` | 自动查找 | `cashflow.ocr.external-skill-script` | 外部合同结构化脚本路径 |
| `CONTRACT_SKILL_PYTHON` | 当前解释器 | `cashflow.ocr.external-skill-python` | 外部脚本Python路径 |
| `CONTRACT_SKILL_TIMEOUT_SEC` | `240` | `cashflow.ocr.external-skill-timeout-seconds` | 外部脚本总超时 |

## 4. 规划中的OCR服务配置

后续如果接入独立OCR服务，建议统一使用`cashflow.ocr`前缀，并通过`provider`区分本地PDFBox、HTTP OCR服务或外部脚本。

```yaml
cashflow:
  ocr:
    enabled: false
    provider: local
    base-url: ""
    api-key: ""
    model: ""
    timeout-seconds: 240
    default-max-pages: 12
    max-file-size-mb: 50
    task-timeout-seconds: 1800
```

规划环境变量：

```bash
CASHFLOW_OCR_ENABLED=false
CASHFLOW_OCR_PROVIDER=local
CASHFLOW_OCR_BASE_URL=
CASHFLOW_OCR_API_KEY=
CASHFLOW_OCR_MODEL=
CASHFLOW_OCR_TIMEOUT_SECONDS=240
```

如果使用HTTP OCR服务，建议提供同步抽取契约：

```http
POST {CASHFLOW_OCR_BASE_URL}/v1/ocr/extract
Authorization: Bearer {CASHFLOW_OCR_API_KEY}
Content-Type: multipart/form-data
```

请求字段：

- `file`：合同文件。
- `file_category`：文件分类。
- `mode`：`text`、`ocr`、`structure`或`auto`。
- `max_pages`：最大页数。

响应`data`应尽量与本文3.2节保持一致，使前端轮询、导入确认和人工编辑页面不需要因OCR提供方变化而改造。

## 5. 规划中的VLM合同理解服务

VLM用于扫描件、复杂表格、印章/手写内容和分期条款理解。建议使用OpenAI兼容的多模态聊天协议，配置前缀为`cashflow.vlm`。

```yaml
cashflow:
  vlm:
    enabled: false
    provider: openai_compatible
    base-url: ""
    api-key: ""
    model: ""
    timeout-seconds: 120
    max-pages: 12
    max-image-bytes: 10485760
    prompt-version: contract-extract-v1
```

规划环境变量：

```bash
CASHFLOW_VLM_ENABLED=false
CASHFLOW_VLM_PROVIDER=openai_compatible
CASHFLOW_VLM_BASE_URL=
CASHFLOW_VLM_API_KEY=
CASHFLOW_VLM_MODEL=
CASHFLOW_VLM_TIMEOUT_SECONDS=120
```

请求结构建议：

```json
{
  "model": "vlm-model-name",
  "temperature": 0,
  "response_format": { "type": "json_object" },
  "messages": [
    {
      "role": "system",
      "content": "你是合同结构化抽取服务，只输出约定JSON，不确定字段返回空值，不得编造金额、日期或主体。"
    },
    {
      "role": "user",
      "content": [
        { "type": "text", "text": "请抽取合同主体、账户、期限和付款计划。" },
        {
          "type": "image_url",
          "image_url": { "url": "data:image/png;base64,{BASE64_PAGE_IMAGE}" }
        }
      ]
    }
  ]
}
```

建议VLM统一输出如下业务JSON，再由Java服务做金额、日期、账号和借贷方向校验：

```json
{
  "contract_info": {
    "title": "",
    "project_name": "",
    "party_a": "",
    "party_b": "",
    "customer_name": "",
    "category": "",
    "start_date": "",
    "end_date": "",
    "part_b_account": "",
    "payment_stages": [
      {
        "stage": "首付款",
        "amount": "10000.00",
        "deadline": "2026-12-31",
        "description": "合同签订后支付"
      }
    ]
  },
  "amount_candidates": [],
  "full_text": "",
  "warnings": []
}
```

VLM结果只能作为候选值，不应绕过用户确认直接写库。导入确认仍使用`POST /api/v1/contracts/import/confirm`，由后端完成金额归一化、日期校验、款项重建和事务提交。

## 6. 后续统一配置建议

1. 本地开发密钥放入环境变量或不纳入Git的`application-local.yml`，不要写入`application.yml`。
2. 测试、预发和生产通过不同profile或配置中心注入`base-url`、模型名、超时和并发限制。
3. OCR/VLM调用需要记录耗时、页数、失败原因和任务ID；日志中屏蔽`Authorization`、完整账号和合同敏感正文。
4. 外部模型调用必须设置连接超时、读取超时、最大页数、最大文件大小和失败降级策略。
5. 若使用云服务处理真实合同，需要先确认数据出境、第三方留存、计费和访问权限；未确认前只使用本地文本解析或脱敏样例。
6. 后续落地`cashflow.ocr`、`cashflow.vlm`配置类时，应同步补充配置元数据、启动参数文档和连通性探测接口，避免只增加环境变量但没有实际客户端读取。

## 7. 当前Java实现状态

- `cashflow.ocr.*`与`cashflow.vlm.*`已绑定到Spring配置类，支持本文列出的`CASHFLOW_OCR_*`、`CASHFLOW_VLM_*`及旧OCR环境变量。
- `GET /api/v1/models/integrations`返回LLM、OCR、VLM是否启用、是否具备必要配置和非敏感参数，不返回API Key。
- VLM使用OpenAI兼容多模态消息协议；扫描件或文本层为空且`cashflow.vlm.ready=true`时，同步识别和异步OCR任务会自动尝试VLM结构化抽取。
- VLM未配置、调用失败或返回内容无法解析时，不影响本地PDF文本解析结果，接口会在`warning`中说明降级原因。
- HTTP OCR与外部Python合同结构化脚本目前只完成配置绑定和状态识别；在获得真实服务地址、鉴权和稳定响应契约前，不发起未定义协议的调用。
