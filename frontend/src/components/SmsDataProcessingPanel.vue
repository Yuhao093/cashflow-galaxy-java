<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue';
import { useRouter } from 'vue-router';

type SmsEvent = {
  id: number;
  time: string;
  status: 'success' | 'parse_fail' | 'map_fail' | 'error' | string;
  message?: string;
  preview?: string;
  original_sms?: string;
  sender?: string;
  bank?: string;
  tail?: string;
  direction?: 'in' | 'out' | string;
  amount?: number;
  balance?: number;
  tx_date?: string;
  rule?: string;
};


type SmsTemplate = {
  id: number;
  name: string;
  sender_keyword: string;
  pattern_text?: string;
  groups?: string[];
  is_enabled?: boolean;
  sort_order?: number;
};

type SmsTemplateModelData = {
  provider?: string;
  default_model?: string;
  models?: string[];
  enabled?: boolean;
  reachable?: boolean;
};

type ModelProbeStatus = 'idle' | 'checking' | 'ok' | 'timeout' | 'unreachable' | 'error';
const MODEL_PROBE_TIMEOUT_MS = 45000;

type TemplateForm = {
  id: number;
  name: string;
  sender_keyword: string;
  pattern_text: string;
  groups_text: string;
  is_enabled: boolean;
  sort_order: number;
};

type SmsRecord = {
  id: number;
  tx_date: string;
  created_at?: string;
  bank_name: string;
  account_tail: string;
  direction: 'in' | 'out' | string;
  amount: number;
  balance: number;
  description: string;
  source: string;
  company_short: string;
};

const router = useRouter();
const apiBase = import.meta.env.VITE_API_BASE ?? '';

const receiveForm = ref({
  from: '',
  date: '',
  content: ''
});

const parseText = ref('');
const parsing = ref(false);
const receiving = ref(false);
const loadingEvents = ref(false);
const loadingRecords = ref(false);
const loadingTemplates = ref(false);

const parseResult = ref<Record<string, any> | null>(null);
const receiveResult = ref<Record<string, any> | null>(null);
const events = ref<SmsEvent[]>([]);
const templates = ref<SmsTemplate[]>([]);
const records = ref<SmsRecord[]>([]);
const panelError = ref('');

const showTemplateModal = ref(false);
const templateSaving = ref(false);
const generatingTemplate = ref(false);
const templateError = ref('');
const llmHint = ref('');
const llmSmsText = ref('');
const llmDebugText = ref('');
const llmModels = ref<string[]>([]);
const loadingLlmModels = ref(false);
const modelEnabled = ref(false);
const selectedLlmModel = ref('');
const probingLlmModels = ref(false);
const llmModelStatusMap = ref<Record<string, ModelProbeStatus>>({});
const selectedEvent = ref<SmsEvent | null>(null);
const copiedEventSms = ref(false);
const clearingEventId = ref<number | null>(null);
const templateForm = ref<TemplateForm>({
  id: 0,
  name: '',
  sender_keyword: '',
  pattern_text: '',
  groups_text: 'tail,direction,amount,balance',
  is_enabled: true,
  sort_order: 100,
});

let pollTimer: number | null = null;

const failEvents = computed(() => events.value.filter((x) => ['map_fail', 'unknown_tail'].includes(x.status)));

const statusText = (status: string): string => {
  return ({ success: '已入库', parsed: '已解析', parse_fail: '模板未识别', map_fail: '账户匹配失败', unknown_tail: '账户尾号未匹配', duplicate: '重复流水，已跳过', ignored: '已忽略', error: '处理异常' } as Record<string,string>)[status] || '待核对';
};
const eventDescription = (ev: SmsEvent) => ev.message && !ev.message.startsWith('模拟短信处理事件：') ? ev.message : [ev.bank, ev.tail ? `尾号 ${ev.tail}` : ''].filter(Boolean).join(' · ') || '无附加说明';
const demoSms = '【演示银行A】尾号7001账户收入￥100.00余额86100.00';
const fmtAmount = (value: number): string => {
  const n = Number(value || 0);
  const abs = Math.abs(n);
  if (abs >= 1e8) return `${(n / 1e8).toFixed(2)}亿`;
  if (abs >= 1e4) return `${(n / 1e4).toFixed(2)}万`;
  return n.toFixed(2);
};

const formatDateTime = (raw: string): string => {
  const text = String(raw || '').trim();
  if (!text) return '-';
  const normalized = text.replace('T', ' ');
  return normalized.length >= 19 ? normalized.slice(0, 19) : normalized;
};

const parseDirectionText = (value: unknown): string => {
  const raw = String(value || '').trim().toLowerCase();
  if (raw === 'in' || raw.includes('收入') || raw.includes('转入')) return '收入';
  if (raw === 'out' || raw.includes('支出') || raw.includes('转出')) return '支出';
  return '-';
};

const parseMoneyText = (value: unknown): string => {
  if (value === null || value === undefined || value === '') return '-';
  const n = Number(value);
  if (!Number.isFinite(n)) return '-';
  return `¥${n.toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`;
};

const eventOriginalSmsText = computed(() => {
  const ev = selectedEvent.value;
  if (!ev) return '';
  const raw = String(ev.original_sms || '').trim();
  if (raw) return raw;
  return '';
});

const openEventDetail = (ev: SmsEvent): void => {
  selectedEvent.value = ev;
  copiedEventSms.value = false;
};

const clearSmsEvent = async (ev: SmsEvent): Promise<void> => {
  const eventId = Number(ev.id || 0);
  if (!eventId) return;
  if (!window.confirm('确认手动清除这条短信账户匹配失败事件吗？')) return;

  clearingEventId.value = eventId;
  try {
    const resp = await fetch(`${apiBase}/api/v1/sms/events/${eventId}`, {
      method: 'DELETE',
      credentials: 'include',
    });
    const payload = await resp.json().catch(() => ({}));
    if (payload?.code !== 0) {
      panelError.value = payload?.message || '事件清除失败';
      return;
    }
    if (selectedEvent.value && Number(selectedEvent.value.id || 0) === eventId) {
      closeEventDetail();
    }
    await loadEvents();
  } catch {
    panelError.value = '事件清除失败';
  } finally {
    clearingEventId.value = null;
  }
};

const closeEventDetail = (): void => {
  selectedEvent.value = null;
  copiedEventSms.value = false;
};

const copyEventSmsText = async (): Promise<void> => {
  const text = String(eventOriginalSmsText.value || '').trim();
  if (!text) return;

  try {
    await navigator.clipboard.writeText(text);
    copiedEventSms.value = true;
    window.setTimeout(() => {
      copiedEventSms.value = false;
    }, 1500);
  } catch {
    const area = document.createElement('textarea');
    area.value = text;
    area.style.position = 'fixed';
    area.style.opacity = '0';
    document.body.appendChild(area);
    area.focus();
    area.select();
    try {
      document.execCommand('copy');
      copiedEventSms.value = true;
      window.setTimeout(() => {
        copiedEventSms.value = false;
      }, 1500);
    } finally {
      document.body.removeChild(area);
    }
  }
};

const loadTemplates = async (): Promise<void> => {
  loadingTemplates.value = true;
  try {
    const resp = await fetch(`${apiBase}/api/v1/sms/templates`, { credentials: 'include' });
    const payload = await resp.json();
    if (payload?.code === 0) {
      templates.value = Array.isArray(payload?.data?.templates) ? payload.data.templates : [];
      return;
    }
    panelError.value = payload?.message || '短信模板列表加载失败';
  } catch {
    panelError.value = '短信模板列表加载失败';
  } finally {
    loadingTemplates.value = false;
  }
};

const parseGroupsText = (raw: string): string[] => {
  return String(raw || '')
    .split(/[\n,，;；]/)
    .map((x) => x.trim())
    .filter(Boolean);
};

const modelStatusText = (status: ModelProbeStatus): string => {
  if (status === 'ok') return '可用';
  if (status === 'timeout') return '超时(慢)';
  if (status === 'unreachable') return '不可达';
  if (status === 'error') return '异常';
  if (status === 'checking') return '检测中';
  return '未检测';
};

const modelOptionLabel = (modelName: string): string => {
  const status = llmModelStatusMap.value[String(modelName || '').trim()] || 'idle';
  return `${modelName}（${modelStatusText(status)}）`;
};

const _probeModel = async (modelName: string): Promise<ModelProbeStatus> => {
  const controller = new AbortController();
  const timer = window.setTimeout(() => controller.abort(), MODEL_PROBE_TIMEOUT_MS);
  try {
    const resp = await fetch(`${apiBase}/api/v1/sms/templates/probe-model?model=${encodeURIComponent(modelName)}`, {
      method: 'GET',
      credentials: 'include',
      signal: controller.signal,
    });
    const payload = await resp.json().catch(() => ({}));
    if (!resp.ok) {
      return 'error';
    }
    if (payload?.code !== 0) {
      return 'error';
    }
    if (typeof payload?.data?.available === 'boolean') return payload.data.available ? 'ok' : 'unreachable';
    const status = String(payload?.data?.status || '').trim();
    if (status === 'ok') {
      return 'ok';
    }
    if (status === 'timeout') {
      return 'timeout';
    }
    if (status === 'unreachable' || status === 'not_installed') {
      return 'unreachable';
    }
    return 'error';
  } catch (error: any) {
    if (error?.name === 'AbortError') {
      return 'timeout';
    }
    return 'unreachable';
  } finally {
    window.clearTimeout(timer);
  }
};

const probeLlmModels = async (): Promise<void> => {
  if (!llmModels.value.length) return;
  probingLlmModels.value = true;
  llmHint.value = `正在检测模型可用性（单模型超时 ${Math.round(MODEL_PROBE_TIMEOUT_MS / 1000)}s）...`;
  try {
    for (const modelName of llmModels.value) {
      llmModelStatusMap.value = {
        ...llmModelStatusMap.value,
        [modelName]: 'checking',
      };
      const status = await _probeModel(modelName);
      llmModelStatusMap.value = {
        ...llmModelStatusMap.value,
        [modelName]: status,
      };
    }
    const summary = llmModels.value
      .map((name) => `${name}:${modelStatusText(llmModelStatusMap.value[name] || 'idle')}`)
      .join('，');
    llmHint.value = `模型检测完成：${summary}`;
  } finally {
    probingLlmModels.value = false;
  }
};

const loadLlmModels = async (): Promise<void> => {
  loadingLlmModels.value = true;
  // Always clear stale options first to avoid showing old provider models.
  llmModels.value = [];
  llmModelStatusMap.value = {};
  try {
    const resp = await fetch(`${apiBase}/api/v1/sms/templates/models`, { credentials: 'include' });
    const payload = await resp.json();
    if (payload?.code !== 0) {
      llmHint.value = '模型列表加载失败';
      return;
    }
    const data = (payload?.data || {}) as SmsTemplateModelData;
    modelEnabled.value = data.enabled === true;
    const models = Array.isArray(data.models)
      ? data.models.map((x) => String(x || '').trim()).filter(Boolean)
      : [];
    llmModels.value = models;
    llmModelStatusMap.value = models.reduce((acc, modelName) => {
      acc[modelName] = llmModelStatusMap.value[modelName] || 'idle';
      return acc;
    }, {} as Record<string, ModelProbeStatus>);

    const preferred = String(selectedLlmModel.value || '').trim();
    const configured = String(data.default_model || '').trim();
    if (preferred && models.includes(preferred)) {
      selectedLlmModel.value = preferred;
    } else if (configured && models.includes(configured)) {
      selectedLlmModel.value = configured;
    } else if (configured) {
      selectedLlmModel.value = configured;
    } else if (models.length > 0) {
      selectedLlmModel.value = models[0];
    }
  } catch {
    llmHint.value = '模型列表暂时不可用，请重新打开重试';
  } finally {
    loadingLlmModels.value = false;
  }
};

const openCreateTemplate = (): void => {
  templateError.value = '';
  llmHint.value = '';
  llmSmsText.value = '';
  llmDebugText.value = '';
  templateForm.value = {
    id: 0,
    name: '',
    sender_keyword: '',
    pattern_text: '',
    groups_text: 'tail,direction,amount,balance',
    is_enabled: true,
    sort_order: 100,
  };
  void loadLlmModels();
  showTemplateModal.value = true;
};

const openEditTemplate = (item: SmsTemplate): void => {
  templateError.value = '';
  llmHint.value = '';
  llmSmsText.value = '';
  llmDebugText.value = '';
  templateForm.value = {
    id: Number(item.id || 0),
    name: String(item.name || ''),
    sender_keyword: String(item.sender_keyword || ''),
    pattern_text: String(item.pattern_text || ''),
    groups_text: Array.isArray(item.groups) ? item.groups.join(',') : 'tail,direction,amount,balance',
    is_enabled: item.is_enabled !== false,
    sort_order: Number(item.sort_order || 100),
  };
  void loadLlmModels();
  showTemplateModal.value = true;
};

const closeTemplateModal = (): void => {
  showTemplateModal.value = false;
};

const generateTemplateByLlm = async (): Promise<void> => {
  const sms = llmSmsText.value.trim();
  if (!sms) {
    templateError.value = '请先输入短信文本';
    return;
  }
  generatingTemplate.value = true;
  templateError.value = '';
  llmHint.value = '';
  llmDebugText.value = '';
  try {
    const resp = await fetch(`${apiBase}/api/v1/sms/templates/generate-regex`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      credentials: 'include',
      body: JSON.stringify({
        content: sms,
        name: templateForm.value.name,
        sender_keyword: templateForm.value.sender_keyword,
        model: selectedLlmModel.value,
      }),
    });
    const payload = await resp.json();
    if (payload?.code !== 0) {
      templateError.value = payload?.message || '模板生成失败';
      if (payload?.debug) {
        llmDebugText.value = JSON.stringify(payload.debug, null, 2);
      }
      return;
    }
    const data = payload?.data || {};
    templateForm.value.name = String(data?.name || templateForm.value.name || 'LLM生成模板');
    templateForm.value.sender_keyword = String(data?.sender_keyword || templateForm.value.sender_keyword || '');
    templateForm.value.pattern_text = String(data?.pattern_text || '');
    templateForm.value.groups_text = Array.isArray(data?.groups) ? data.groups.join(',') : templateForm.value.groups_text;
    llmHint.value = String(data?.explanation || '候选模板已生成，请核对字段后保存。');
    if (data?.debug) {
      llmDebugText.value = JSON.stringify(data.debug, null, 2);
    }
  } catch {
    templateError.value = '调用模板生成服务失败';
  } finally {
    generatingTemplate.value = false;
  }
};

const saveTemplate = async (): Promise<void> => {
  templateSaving.value = true;
  templateError.value = '';
  const groups = parseGroupsText(templateForm.value.groups_text);
  if (!templateForm.value.name.trim()) {
    templateSaving.value = false;
    templateError.value = '模板名称不能为空';
    return;
  }
  if (!templateForm.value.pattern_text.trim()) {
    templateSaving.value = false;
    templateError.value = '正则模板不能为空';
    return;
  }

  try {
    const payload = {
      name: templateForm.value.name.trim(),
      sender_keyword: templateForm.value.sender_keyword.trim(),
      pattern_text: templateForm.value.pattern_text.trim(),
      groups,
      is_enabled: !!templateForm.value.is_enabled,
      sort_order: Number(templateForm.value.sort_order || 100),
    };
    const isEdit = Number(templateForm.value.id || 0) > 0;
    const url = isEdit
      ? `${apiBase}/api/v1/sms/templates/${templateForm.value.id}`
      : `${apiBase}/api/v1/sms/templates`;
    const resp = await fetch(url, {
      method: isEdit ? 'PATCH' : 'POST',
      headers: { 'Content-Type': 'application/json' },
      credentials: 'include',
      body: JSON.stringify(payload),
    });
    const result = await resp.json();
    if (result?.code !== 0) {
      templateError.value = result?.message || '模板保存失败';
      return;
    }
    showTemplateModal.value = false;
    await loadTemplates();
  } catch {
    templateError.value = '模板保存失败';
  } finally {
    templateSaving.value = false;
  }
};

const deleteTemplate = async (item: SmsTemplate): Promise<void> => {
  if (!window.confirm(`确认删除模板「${item.name}」吗？`)) return;
  try {
    const resp = await fetch(`${apiBase}/api/v1/sms/templates/${item.id}`, {
      method: 'DELETE',
      credentials: 'include',
    });
    const payload = await resp.json();
    if (payload?.code !== 0) {
      panelError.value = payload?.message || '删除模板失败';
      return;
    }
    await loadTemplates();
  } catch {
    panelError.value = '删除模板失败';
  }
};

const toggleTemplateEnabled = async (item: SmsTemplate): Promise<void> => {
  try {
    const resp = await fetch(`${apiBase}/api/v1/sms/templates/${item.id}`, {
      method: 'PATCH',
      headers: { 'Content-Type': 'application/json' },
      credentials: 'include',
      body: JSON.stringify({ is_enabled: !(item.is_enabled !== false) }),
    });
    const payload = await resp.json();
    if (payload?.code !== 0) {
      panelError.value = payload?.message || '模板状态更新失败';
      return;
    }
    await loadTemplates();
  } catch {
    panelError.value = '模板状态更新失败';
  }
};

const loadEvents = async (): Promise<void> => {
  if (loadingEvents.value) return;
  loadingEvents.value = true;
  try {
    const resp = await fetch(`${apiBase}/api/v1/sms/events?limit=100`, { credentials: 'include' });
    const payload = await resp.json();
    if (payload?.code === 0) {
      events.value = Array.isArray(payload?.data?.events) ? payload.data.events : [];
    }
  } catch {
    panelError.value = '短信监测事件加载失败';
  } finally {
    loadingEvents.value = false;
  }
};

const loadRecords = async (): Promise<void> => {
  loadingRecords.value = true;
  try {
    const resp = await fetch(`${apiBase}/api/v1/sms/records?source=sms&limit=10&offset=0`, { credentials: 'include' });
    const payload = await resp.json();
    if (payload?.code === 0) {
      records.value = Array.isArray(payload?.data) ? payload.data : [];
    }
  } catch {
    panelError.value = '短信入库记录加载失败';
  } finally {
    loadingRecords.value = false;
  }
};

const runParseTest = async (): Promise<void> => {
  if (parsing.value || !parseText.value.trim()) return;
  parsing.value = true;
  panelError.value = '';
  parseResult.value = null;
  try {
    const url = `${apiBase}/api/v1/sms/test?content=${encodeURIComponent(parseText.value.trim())}`;
    const resp = await fetch(url, { credentials: 'include' });
    const payload = await resp.json();
    if (payload?.code === 0) {
      parseResult.value = payload?.data?.parsed ?? null;
      return;
    }
    panelError.value = payload?.message || '短信解析失败';
  } catch {
    panelError.value = '短信解析请求失败';
  } finally {
    parsing.value = false;
  }
};

const submitReceive = async (): Promise<void> => {
  if (receiving.value || !receiveForm.value.content.trim()) return;
  receiving.value = true;
  panelError.value = '';
  receiveResult.value = null;

  try {
    const resp = await fetch(`${apiBase}/api/v1/sms/receive`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      credentials: 'include',
      body: JSON.stringify({
        from: receiveForm.value.from.trim(),
        date: receiveForm.value.date || undefined,
        content: receiveForm.value.content.trim()
      })
    });
    const payload = await resp.json();
    receiveResult.value = payload;
    await Promise.all([loadEvents(), loadRecords()]);
  } catch {
    panelError.value = '短信接入失败';
  } finally {
    receiving.value = false;
  }
};

const gotoPanorama = (): void => {
  router.push({
    path: '/cash-panorama',
    query: { s: '现金流全景分析', t: '现金流全景图' }
  });
};

const gotoTrend = (): void => {
  router.push({
    path: '/cash-panorama',
    query: { s: '现金流全景分析', t: '现金变化趋势分析' }
  });
};

onMounted(async () => {
  await Promise.all([loadTemplates(), loadEvents(), loadRecords(), loadLlmModels()]);
  pollTimer = window.setInterval(() => {
    loadEvents();
  }, 5000);
});

onBeforeUnmount(() => {
  if (pollTimer) {
    window.clearInterval(pollTimer);
    pollTimer = null;
  }
});
</script>

<template>
  <section class="sms-panel">
    <div class="sms-grid">
      <article class="card card-receive">
        <div class="card-head-row">
          <h4>收付款短信接入</h4>
        </div>
        <div class="form-grid receive-form-grid">
          <label>
            发送方
            <input v-model="receiveForm.from" type="text" placeholder="短信网关号码/渠道" />
          </label>
          <label>
            接收时间
            <input v-model="receiveForm.date" type="datetime-local" />
          </label>
        </div>
        <label class="full">
          短信正文
          <textarea v-model="receiveForm.content" rows="5" placeholder="粘贴银行收付款短信原文"></textarea>
        </label>
        <div class="card-action-center">
          <button type="button" class="primary-btn" :disabled="receiving || !receiveForm.content.trim()" @click="submitReceive">{{ receiving ? '处理中...' : '接入短信' }}</button>
        </div>
        <div v-if="receiveResult" class="result-box">
          <div role="status">{{ receiveResult.message || '已收到处理结果' }}</div>
        </div>
      </article>

      <article class="card card-templates">
        <div class="card-head-row">
          <h4>解析模板</h4>
        </div>
        <div v-if="loadingTemplates" class="muted">模板加载中...</div>
        <div v-else class="template-list">
          <div v-for="item in templates" :key="item.id || item.name" class="template-row">
            <span class="template-name" :title="item.name">{{ item.name }}</span>
            <span class="template-bank">{{ item.sender_keyword || '通用' }}</span>
            <span class="template-status" :class="item.is_enabled === false ? 'off' : 'on'">{{ item.is_enabled === false ? '停用' : '启用' }}</span>
            <div class="template-actions">
              <button type="button" class="mini-btn" @click="openEditTemplate(item)">编辑</button>
              <button type="button" class="mini-btn" @click="toggleTemplateEnabled(item)">{{ item.is_enabled === false ? '启用' : '停用' }}</button>
              <button type="button" class="mini-btn danger" @click="deleteTemplate(item)">删除</button>
            </div>
          </div>
        </div>
        <div class="card-footer-actions">
          <button type="button" class="ghost-btn" @click="openCreateTemplate">添加模板</button>
        </div>
      </article>

      <article class="card card-parse">
        <div class="card-head-row">
          <h4>短信解析测试</h4>
          <button class="text-action" type="button" :disabled="parsing" @click="parseText = demoSms; parseResult = null">填入示例</button>
        </div>
        <textarea v-model="parseText" aria-label="待测试短信" @input="parseResult = null" rows="3" placeholder="粘贴短信以核对账户、金额与余额；测试不写入流水。"></textarea>
        <div class="result-wrap">
          <div v-if="!parseResult" class="parse-placeholder">解析结果将在这里显示</div>
          <div v-else class="result-grid parse-result-grid" aria-live="polite">
            <div class="metric-card"><span>规则</span><strong class="metric-ellipsis">{{ parseResult?.rule || '-' }}</strong></div>
            <div class="metric-card"><span>银行</span><strong class="metric-ellipsis metric-bank-value">{{ parseResult?.bank_hint || '-' }}</strong></div>
            <div class="metric-card"><span>尾号</span><strong class="metric-ellipsis">{{ parseResult?.account_tail || '-' }}</strong></div>
            <div class="metric-card"><span>方向</span><strong class="metric-ellipsis metric-direction-value">{{ parseDirectionText(parseResult?.direction) }}</strong></div>
            <div class="metric-card"><span>金额</span><strong class="metric-amount-value">{{ parseMoneyText(parseResult?.amount) }}</strong></div>
            <div class="metric-card"><span>余额</span><strong class="metric-balance-value">{{ parseMoneyText(parseResult?.balance) }}</strong></div>
          </div>
        </div>
        <div class="card-action-center">
          <button type="button" class="ghost-btn" :disabled="parsing || !parseText.trim()" @click="runParseTest">{{ parsing ? '解析中...' : '测试解析' }}</button>
        </div>
      </article>

      <article class="card card-fail">
        <div class="card-head-row">
          <h4>账户匹配异常</h4>
        </div>
        <div class="warn-count" :class="{ attention: failEvents.length > 0 }">待核对：{{ failEvents.length }}</div>
        <ul class="event-list">
          <li v-if="!failEvents.length" class="muted">暂无匹配失败事件</li>
          <li v-for="ev in failEvents" :key="ev.id">
            <span>{{ ev.time }}</span>
            <strong>{{ statusText(ev.status) }} · {{ eventDescription(ev) }}</strong>
            <div class="event-actions">
              <button type="button" class="event-clear-btn" :disabled="clearingEventId === ev.id" @click="clearSmsEvent(ev)">
                {{ clearingEventId === ev.id ? '清除中...' : '手动清除' }}
              </button>
            </div>
          </li>
        </ul>
      </article>

      <article class="card card-events">
        <h4>短信处理事件</h4>
        <div class="warn-count neutral">当前事件数：{{ events.length }}</div>
        <div v-if="loadingEvents && !events.length" class="muted">事件加载中...</div>
        <ul v-else class="event-list">
          <li v-if="!events.length" class="muted">暂无事件</li>
          <li v-for="ev in events" :key="ev.id">
            <span class="status" :class="ev.status">{{ statusText(ev.status) }}</span>
            <strong>{{ eventDescription(ev) }}</strong>
            <em>{{ ev.time }}</em>
            <button type="button" class="event-detail-btn" @click="openEventDetail(ev)">查看详情</button>
          </li>
        </ul>
      </article>

      <article class="card card-records">
        <h4>近期入库流水</h4>
        <div class="jump-row">
          <button type="button" class="ghost-btn" @click="gotoPanorama">现金流全景图</button>
          <button type="button" class="ghost-btn" @click="gotoTrend">收支趋势</button>
        </div>
        <div v-if="loadingRecords" class="muted">入库记录加载中...</div>
        <div v-else class="record-table-wrap">
          <table class="record-table">
            <thead>
              <tr>
                <th>日期</th>
                <th>银行/尾号</th>
                <th>方向</th>
                <th>金额</th>
              </tr>
            </thead>
            <tbody>
              <tr v-if="!records.length">
                <td colspan="4" class="muted">暂无记录</td>
              </tr>
              <tr v-for="row in records" :key="row.id">
                <td :title="formatDateTime(row.created_at || row.tx_date)">{{ formatDateTime(row.created_at || row.tx_date).slice(5,16) }}</td>
                <td>{{ row.bank_name }} / ****{{ row.account_tail }}</td>
                <td :class="row.direction === 'in' ? 'positive' : 'negative'">{{ row.direction === 'in' ? '收入' : '支出' }}</td>
                <td>{{ fmtAmount(row.amount) }}</td>
              </tr>
            </tbody>
          </table>
        </div>
      </article>
    </div>

    <div v-if="showTemplateModal" class="modal-mask" @click.self="closeTemplateModal">
      <article class="template-modal">
        <header class="template-modal-head">
          <h4>{{ templateForm.id ? '编辑短信模板' : '新增短信模板' }}</h4>
          <button type="button" class="close-btn" @click="closeTemplateModal">关闭</button>
        </header>

        <label>
          短信文本
          <textarea v-model="llmSmsText" rows="4" placeholder="粘贴脱敏样例短信，再生成候选模板"></textarea>
        </label>
        <div class="modal-btn-row">
          <label class="llm-model-field">
            生成模型
            <select v-model="selectedLlmModel" :disabled="!modelEnabled || loadingLlmModels || generatingTemplate">
              <option value="">默认模型</option>
              <option v-for="modelName in llmModels" :key="modelName" :value="modelName">{{ modelOptionLabel(modelName) }}</option>
            </select>
          </label>
          <button
            type="button"
            class="ghost-btn"
            :disabled="!modelEnabled || loadingLlmModels || probingLlmModels || generatingTemplate || !llmModels.length"
            @click="probeLlmModels"
          >
            {{ probingLlmModels ? '检测中...' : '探测模型可用性' }}
          </button>
          <button type="button" class="primary-btn" :disabled="generatingTemplate" @click="generateTemplateByLlm">
            {{ generatingTemplate ? '生成中...' : (modelEnabled ? '生成候选模板' : '本地生成模板') }}
          </button>
          <span v-if="!modelEnabled && !llmHint" class="muted">未启用远程模型，使用本地规则合成。</span>
          <span v-if="llmHint" class="muted">{{ llmHint }}</span>
        </div>

        <div class="form-grid modal-grid">
          <label>
            模板名称
            <input v-model="templateForm.name" type="text" placeholder="例如：演示银行A对公模板" />
          </label>
          <label>
            发送方关键词
            <input v-model="templateForm.sender_keyword" type="text" placeholder="例如：演示银行A" />
          </label>
          <label>
            排序权重（越小越优先）
            <input v-model.number="templateForm.sort_order" type="number" min="0" max="10000" />
          </label>
          <label>
            状态
            <select v-model="templateForm.is_enabled">
              <option :value="true">启用</option>
              <option :value="false">停用</option>
            </select>
          </label>
        </div>

        <label>
          捕获组（逗号分隔，需包含 tail,direction,amount,balance）
          <input v-model="templateForm.groups_text" type="text" placeholder="tail,day,hms,direction,amount,balance" />
        </label>

        <label>
          正则模板（RE2/J，跨行匹配）
          <textarea v-model="templateForm.pattern_text" rows="6" placeholder="输入或生成候选正则"></textarea>
        </label>

        <div class="modal-btn-row">
          <button type="button" class="ghost-btn" @click="closeTemplateModal">取消</button>
          <button type="button" class="primary-btn" :disabled="templateSaving" @click="saveTemplate">
            {{ templateSaving ? '保存中...' : '确认导入模板库' }}
          </button>
        </div>

        <details v-if="llmDebugText" class="llm-debug-panel">
          <summary>模型返回调试信息</summary>
          <pre>{{ llmDebugText }}</pre>
        </details>

        <div v-if="templateError" class="error-box">{{ templateError }}</div>
      </article>
    </div>

    <div v-if="selectedEvent" class="modal-mask" @click.self="closeEventDetail">
      <article class="event-modal">
        <header class="template-modal-head">
          <h4>短信处理事件 - 事件详情</h4>
          <button type="button" class="close-btn" @click="closeEventDetail">关闭</button>
        </header>
        <div class="event-meta-grid">
          <div><span>状态</span><strong>{{ statusText(selectedEvent.status) }}</strong></div>
          <div><span>时间</span><strong>{{ selectedEvent.time || '-' }}</strong></div>
          <div><span>银行</span><strong>{{ selectedEvent.bank || '-' }}</strong></div>
          <div><span>尾号</span><strong>{{ selectedEvent.tail ? `****${selectedEvent.tail}` : '-' }}</strong></div>
        </div>
        <section class="event-sms-card">
          <h5>原短信</h5>
          <pre>{{ eventOriginalSmsText || '此事件未留存原文' }}</pre>
        </section>
        <div class="modal-btn-row">
          <button type="button" class="ghost-btn" :disabled="!eventOriginalSmsText" @click="copyEventSmsText">{{ copiedEventSms ? '已复制' : '复制短信原文' }}</button>
          <button type="button" class="ghost-btn" @click="closeEventDetail">关闭</button>
        </div>
      </article>
    </div>

    <div v-if="panelError" class="error-box">{{ panelError }}</div>
  </section>
</template>

<style scoped>
.sms-panel {
  margin-top: 12px;
  display: grid;
  gap: 12px;
}

.sms-grid { display:grid; grid-template-columns:repeat(3,minmax(0,1fr)); gap:14px; }
.card { display:flex; flex-direction:column; gap:12px; min-width:0; padding:16px; border:1px solid var(--cf-line); border-radius:10px; background:var(--cf-surface); --card-accent:var(--cf-ink); --card-accent-soft:var(--cf-inset); }
.card h4 { font-size:15px; font-weight:600; color:var(--cf-ink); margin:0; }
.card-head-row, .card > h4 { display:flex; align-items:center; justify-content:space-between; min-height:28px; padding-bottom:10px; border-bottom:1px solid var(--cf-line); gap:8px; }
.text-action { border:0; background:transparent; color:var(--arco-primary); font:inherit; font-size:12px; padding:3px 2px; cursor:pointer; }
.parse-placeholder { color:var(--cf-muted); background:var(--cf-inset); padding:14px; font-size:13px; border-radius:6px; }
.card p {
  margin: 0;
  color: #4e5969;
  font-size: 0.78rem;
  line-height: 1.45;
}

.card h4 + .form-grid,
.card h4 + textarea,
.card h4 + .card-head-row,
.card h4 + .card-action-center,
.card-head-row + .warn-count,
.card-head-row + .template-list,
.card-head-row + .event-list {
  margin-top: 6px;
}

.card strong {
  color: var(--card-accent, #3f2927);
}

.form-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
}

.receive-form-grid {
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
  align-items: start;
}

label {
  display: grid;
  gap: 6px;
  color: #4e5969;
  font-size: 0.74rem;
}

input,
textarea,
select {
  border: 1px solid #c9cdd4;
  border-radius: 6px;
  padding: 7px 9px;
  font-size: 0.78rem;
  color: #1d2129;
  background: #fff;
}

.receive-form-grid input {
  width: 100%;
  height: 40px;
}

.receive-form-grid input[type='datetime-local'] {
  min-height: 40px;
  line-height: 1;
  padding-top: 0;
  padding-bottom: 0;
}

input:focus-visible,
textarea:focus-visible,
select:focus-visible {
  outline: 2px solid var(--card-accent, #165dff);
  outline-offset: 1px;
}

textarea {
  resize: vertical;
  min-height: 82px;
}

.card-action-center,
.card-footer-actions {
  display: flex;
  justify-content: center;
  align-items: center;
  height: 40px;
}

.card-action-center {
  margin-top: auto;
}

.card-footer-actions {
  margin-top: auto;
}

.primary-btn,
.ghost-btn {
  border-radius: 8px;
  padding: 7px 16px;
  border: 1px solid #e5e6eb;
  cursor: pointer;
  font-weight: 600;
  font-size: 0.78rem;
  transition: background-color 0.16s ease, border-color 0.16s ease, color 0.16s ease, transform 0.16s ease;
  align-self: center;
}

.primary-btn {
  background: var(--arco-primary);
  border-color: #165dff;
  color: #ffffff;
  min-width: 120px;
  box-shadow: 0 6px 14px rgba(22, 93, 255, 0.14);
}

.primary-btn:hover {
  background: var(--arco-primary-hover);
  border-color: #0e42d2;
  transform: translateY(-1px);
}

.ghost-btn {
  background: #fff;
  color: #0e42d2;
  border-color: #e5e6eb;
  min-width: 108px;
}

.ghost-btn:hover {
  background: rgba(22, 93, 255, 0.12);
  border-color: #165dff;
  transform: translateY(-1px);
}

.card-receive .primary-btn,
.card-templates .primary-btn,
.card-parse .primary-btn {
  min-width: 128px;
}

.primary-btn:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}

.result-box {
  border: 1px solid var(--card-accent-soft, #e5e6eb);
  border-radius: 6px;
  background: var(--cf-inset);
  padding: 8px;
  color: #1d2129;
  font-size: 0.76rem;
  display: grid;
  gap: 4px;
}

.template-list {
  display: grid;
  gap: 6px;
  max-height: 196px;
  overflow: auto;
}

.template-row {
  display: flex;
  justify-content: space-between;
  align-items: center;
  border: 1px solid var(--card-accent-soft, #e5e6eb);
  background: var(--cf-inset);
  color: #1d2129;
  border-radius: 6px;
  padding: 6px 8px;
  font-size: 0.74rem;
  gap: 8px;
}

.template-name {
  flex: 1;
  min-width: 0;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  color: #1d2129;
}

.template-bank {
  margin-left: 8px;
  border: 1px solid var(--card-accent, #dcc8c8);
  border-radius: 999px;
  padding: 1px 7px;
  color: var(--card-accent, #165dff);
  background: var(--card-accent-soft, #e8f3ff);
}

.template-status {
  font-size: 0.72rem;
  border-radius: 999px;
  padding: 1px 7px;
  border: 1px solid #e5e6eb;
  color: #86909c;
  background: #f7f8fa;
}

.template-status.on {
  color: #0f766e;
  border-color: #95d5d6;
  background: #f2f7ff;
}

.template-status.off {
  color: #9a3412;
  border-color: #f2cfaa;
  background: #f7f8fa;
}

.template-actions {
  display: inline-flex;
  gap: 5px;
}

.mini-btn {
  border: 1px solid #e5e6eb;
  border-radius: 4px;
  background: #fff;
  color: #1d2129;
  font-size: 0.7rem;
  padding: 2px 7px;
  cursor: pointer;
}

.mini-btn:hover {
  background: #f7f8fa;
}

.mini-btn.danger {
  border-color: #f2bfbe;
  color: #b91c1c;
}

.result-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
  width: 100%;
}

.result-grid > div {
  border: 1px solid #e5e6eb;
  border-radius: 6px;
  background: #f7f8fa;
  padding: 7px;
  display: grid;
  gap: 3px;
}

.result-grid span {
  color: var(--card-accent, #4e5969);
  font-size: 0.72rem;
}

.result-grid strong {
  color: #3f2927;
  font-size: 0.8rem;
}

.result-wrap {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding-right: 4px;
}

.result-wrap::-webkit-scrollbar {
  width: 4px;
}

.result-wrap::-webkit-scrollbar-thumb {
  background: rgba(0, 0, 0, 0.2);
  border-radius: 2px;
}

.parse-result-grid {
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 4px;
  align-content: start;
  max-width: 100%;
  padding-top: 0;
}

.metric-card {
  min-width: 0;
  padding: 4px;
  border-radius: 3px;
  background: #f7f8fa;
  border: 1px solid #e5e6eb;
}

.metric-card span {
  display: block;
  font-size: 0.66rem;
  margin-bottom: 2px;
  color: #888;
  font-weight: 500;
}

.metric-card strong {
  line-height: 1.2;
  font-size: 0.73rem;
  color: #333;
  word-break: break-word;
}

.metric-ellipsis {
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.parse-result-grid strong {font-variant-numeric:tabular-nums;}
.warn-count {
  color: var(--card-accent, #a15d18);
  font-weight: 600;
  font-size: 0.82rem;
}

.warn-count.neutral {
  color: #4e5969;
}

.hint-note {
  font-size: 0.7rem;
  color: #4e5969;
}

.event-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: grid;
  gap: 6px;
  align-content: start;
}

.card-fail .event-list,
.card-events .event-list {
  flex: 1;
  min-height: 0;
  max-height: none;
  overflow: auto;
}

.card-fail,
.card-events {
  min-height: 0;
}

.event-list li {
  border: 1px solid #e5e6eb;
  border-radius: 6px;
  padding: 8px;
  display: grid;
  gap: 4px;
  background: #f7f8fa;
}

.event-actions {
  display: flex;
  justify-content: flex-start;
}

.status {
  font-size: 0.74rem;
  font-weight: 600;
}

.status.success {
  color: #0f766e;
}

.status.parse_fail,
.status.error {
  color: #dc2626;
}

.status.map_fail {
  color: #d97706;
}

.event-list em {
  color: var(--card-accent, #4e5969);
  font-style: normal;
  font-size: 0.74rem;
}

.event-detail-btn {
  justify-self: start;
  border: 1px solid var(--card-accent, #e5e6eb);
  background: #ffffff;
  color: var(--card-accent, #165dff);
  border-radius: 4px;
  padding: 2px 8px;
  font-size: 0.72rem;
  cursor: pointer;
}

.event-detail-btn:hover {
  background: var(--card-accent-soft, #e8f3ff);
  border-color: var(--card-accent, #be9d9f);
}

.event-clear-btn {
  border: 1px solid #c97b2b;
  background: #f7f8fa;
  color: #b45309;
  border-radius: 4px;
  padding: 2px 8px;
  font-size: 0.72rem;
  cursor: pointer;
}

.event-clear-btn:hover {
  background: #fff0dd;
  border-color: #b45309;
}

.event-clear-btn:disabled {
  opacity: 0.65;
  cursor: not-allowed;
}

.jump-row {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
  margin-top: -2px;
}

.record-table-wrap {
  margin-top: 2px;
  max-height: 188px;
  overflow-x: auto;
  overflow-y: auto;
  border: 1px solid #e5e6eb;
  border-radius: 6px;
}

.record-table {width:100%;min-width:0;border-collapse:collapse;table-layout:fixed;font-size:12px;font-variant-numeric:tabular-nums;}
.record-table :is(th,td) {text-align:left;padding:7px 5px;border-bottom:1px solid var(--cf-line);overflow-wrap:anywhere;line-height:1.45;}
.record-table :is(th,td):nth-child(1){width:28%;} .record-table :is(th,td):nth-child(2){width:32%;}
.record-table :is(th,td):nth-child(3){width:16%;} .record-table :is(th,td):nth-child(4){text-align:right;}
.record-table th {
  color: var(--card-accent, #4e5969);
  font-weight: 600;
  background: #f7f8fa;
}

.positive {
  color: var(--income);
}

.negative {
  color: var(--expense);
}

.muted {
  color: #4e5969;
}

.error-box {
  border: 1px solid #bedaff;
  color: #165dff;
  background: #e8f3ff;
  border-radius: 6px;
  padding: 8px 10px;
  font-size: 0.76rem;
}

.modal-mask {
  position: fixed;
  inset: 0;
  background: rgba(15, 23, 42, 0.35);
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 20px;
  z-index: 999;
}

.template-modal {
  width: min(820px, 100%);
  max-height: calc(100vh - 40px);
  overflow: auto;
  border-radius: 8px;
  border: 1px solid #e5e6eb;
  background: #fff;
  padding: 14px;
  display: grid;
  gap: 10px;
}

.event-modal {
  width: min(760px, 100%);
  max-height: calc(100vh - 40px);
  overflow: auto;
  border-radius: 8px;
  border: 1px solid #e5e6eb;
  background: #fff;
  padding: 14px;
  display: grid;
  gap: 10px;
}

.event-meta-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
}

.event-meta-grid > div {
  border: 1px solid #e5e6eb;
  border-radius: 6px;
  background: #ffffff;
  padding: 8px;
  display: grid;
  gap: 4px;
}

.event-meta-grid span {
  color: #4e5969;
  font-size: 0.72rem;
}

.event-meta-grid strong {
  color: #3f2927;
  font-size: 0.82rem;
}

.event-sms-card {
  border: 1px solid #e5e6eb;
  border-radius: 6px;
  background: #fff;
  padding: 10px;
  display: grid;
  gap: 6px;
}

.event-sms-card h5 {
  margin: 0;
  color: #3f2927;
  font-size: 0.84rem;
}

.event-sms-card pre {
  margin: 0;
  white-space: pre-wrap;
  word-break: break-word;
  max-height: 320px;
  overflow: auto;
  border: 1px solid #f2f3f5;
  border-radius: 6px;
  background: #ffffff;
  padding: 10px;
  color: #4e5969;
  font-size: 0.76rem;
  line-height: 1.45;
}

.template-modal-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
}

.close-btn {
  border: 1px solid #e5e6eb;
  border-radius: 4px;
  background: #fff;
  color: #4e5969;
  font-size: 0.74rem;
  padding: 4px 8px;
  cursor: pointer;
}

.modal-grid {
  margin-top: 2px;
}

.modal-btn-row {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.llm-model-field {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  margin: 0;
  color: #86909c;
  font-size: 0.76rem;
}

.llm-model-field select {
  min-width: 240px;
}

.llm-debug-panel {
  border: 1px solid #e5e6eb;
  border-radius: 6px;
  background: #ffffff;
  padding: 8px;
}

.llm-debug-panel summary {
  cursor: pointer;
  color: #1d2129;
  font-size: 0.76rem;
  font-weight: 600;
}

.llm-debug-panel pre {
  margin: 8px 0 0;
  max-height: 220px;
  overflow: auto;
  white-space: pre-wrap;
  word-break: break-word;
  background: #ffffff;
  border: 1px solid #e5e6eb;
  border-radius: 6px;
  padding: 8px;
  font-size: 0.72rem;
  line-height: 1.35;
  color: #4e5969;
}

.sms-grid .card {height:auto; min-height:0; box-shadow:none;}
.card :is(.card-action-center,.card-footer-actions) { justify-content:flex-start; height:auto; margin-top:auto; }
.card button:disabled { opacity:.5; cursor:not-allowed; }
.card .primary-btn, .card .ghost-btn { min-width:0; height:34px; padding:0 14px; border-radius:6px; box-shadow:none; transform:none; }
.card :is(.event-list,.template-list,.record-table-wrap) {max-height:235px; overflow:auto;}
.card .template-row {display:grid; grid-template-columns:minmax(0,1fr) auto; gap:6px; background:white; padding:8px 0; border:0; border-bottom:1px solid var(--cf-line); border-radius:0;}
.template-row .template-bank {display:none;} .template-row .template-actions {grid-column:1/-1;}
.template-row .template-name {white-space:normal;}
.template-row .mini-btn {padding:2px 6px; font-size:12px;} .template-status.on {background:#edf5f2; color:#296a53; border:0;}
.card .event-list li {background:var(--cf-inset);border:0; padding:10px 12px;}
.card .event-list strong {color:var(--cf-ink);font-size:13px;font-weight:500;}
.card .event-list em, .muted, .warn-count {color:var(--cf-muted);} .warn-count.attention,.status.unknown_tail,.status.map_fail {color:#915713;}
.card .event-detail-btn {border:0;padding:3px 0;color:var(--arco-primary);background:transparent;}
.card .status.success,.card .status.parsed {color:#267259;}
.card .result-grid span, .card label {color:var(--cf-muted);font-size:12px;}
.card .metric-card {border:0;background:var(--cf-inset);padding:8px;} .card .metric-card strong {color:var(--cf-ink);}
.card :is(input,textarea) {width:100%;min-width:0;box-sizing:border-box;border-color:var(--cf-control);}
.card .receive-form-grid input {height:36px;min-height:36px;}
.card .template-list,.card .event-list {align-content:start;}
@media(max-width:1240px){.sms-grid {grid-template-columns:repeat(2,minmax(0,1fr));}}
@media(max-width:800px){.sms-grid {grid-template-columns:minmax(0,1fr);} .llm-model-field select {min-width:0;max-width:100%;}}
</style>
