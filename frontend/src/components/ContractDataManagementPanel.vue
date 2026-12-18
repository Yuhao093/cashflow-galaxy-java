<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue';

type ContractRow = {
  id: number;
  title: string;
  project_name: string;
  party_a: string;
  party_b: string;
  customer_name: string;
  category: string;
  lifecycle_status: string;
  start_date?: string;
  end_date?: string;
  item_count: number;
  contract_amount_total: number;
  is_deleted: number;
  create_datetime?: string;
};

type ContractItem = {
  id?: number;
  amount: number;
  remark: string;
  bill_type: 'receivable' | 'payable';
  due_date?: string;
  lifecycle_status?: string;
  is_finished?: number;
  is_deleted?: number;
};

type ContractDetail = {
  id: number;
  title: string;
  project_name: string;
  party_a: string;
  party_b: string;
  customer_name: string;
  part_b_account: string;
  category: string;
  lifecycle_status: string;
  flow_type: string;
  flow_type_label: string;
  start_date?: string;
  end_date?: string;
  description?: string;
  origin_text?: string;
};

type RemarkSource = 'draft' | 'detail';

const apiBase = (import.meta.env.VITE_API_BASE ?? '').replace(/\/$/, '');
const loading = ref(false);
const parsing = ref(false);
const saving = ref(false);
const statusText = ref('');
const syncNotice = ref('');
const parseProgress = ref(0);
const parseStageText = ref('');
const parseTaskId = ref('');
const parseElapsedSeconds = ref(0);
const selectedId = ref<number>(0);
const contracts = ref<ContractRow[]>([]);
const includeDeleted = ref(false);

const ACTIVE_PARSE_TASK_KEY = 'cfg_contract_ocr_active_task';
let parsePollTimer: ReturnType<typeof setInterval> | null = null;
let parseElapsedTimer: ReturnType<typeof setInterval> | null = null;

const filter = reactive({
  keyword: ''
});

const detail = reactive<ContractDetail>({
  id: 0,
  title: '',
  project_name: '',
  party_a: '',
  party_b: '',
  customer_name: '',
  part_b_account: '',
  category: '未分类',
  lifecycle_status: 'active',
  flow_type: 'unknown',
  flow_type_label: '未判定',
  start_date: '',
  end_date: '',
  description: '',
  origin_text: ''
});

const detailItems = ref<ContractItem[]>([]);

const importDraft = reactive({
  file: null as File | null,
  mode: 'pdfplumber',
  file_category: '合同',
  file_name: '',
  title: '',
  origin_text: '',
  category: '未分类',
  project_name: '',
  party_a: '',
  party_b: '',
  customer_name: '',
  start_date: '',
  end_date: '',
  part_b_account: '',
  items: [] as ContractItem[]
});

const remarkEditor = reactive({
  visible: false,
  source: 'draft' as RemarkSource,
  index: -1,
  text: ''
});

const selectedRow = computed(() => contracts.value.find((x) => x.id === selectedId.value));
const parseElapsedText = computed(() => {
  const total = Number(parseElapsedSeconds.value || 0);
  const m = Math.floor(total / 60);
  const s = total % 60;
  return `${String(m).padStart(2, '0')}:${String(s).padStart(2, '0')}`;
});

const fetchJson = async (url: string, options: RequestInit = {}) => {
  const res = await fetch(`${apiBase}${url}`, {
    credentials: 'include',
    ...options
  });
  const json = await res.json();
  if (!res.ok || json?.code !== 0) {
    throw new Error(json?.detail || json?.message || `HTTP ${res.status}`);
  }
  return json?.data;
};

const setActiveParseTask = (taskId: string) => {
  parseTaskId.value = taskId;
  if (taskId) {
    localStorage.setItem(ACTIVE_PARSE_TASK_KEY, taskId);
    return;
  }
  localStorage.removeItem(ACTIVE_PARSE_TASK_KEY);
};

const stopParsePolling = () => {
  if (!parsePollTimer) return;
  clearInterval(parsePollTimer);
  parsePollTimer = null;
};

const startParseElapsed = () => {
  parseElapsedSeconds.value = 0;
  if (parseElapsedTimer) {
    clearInterval(parseElapsedTimer);
  }
  parseElapsedTimer = setInterval(() => {
    parseElapsedSeconds.value += 1;
  }, 1000);
};

const stopParseElapsed = () => {
  if (!parseElapsedTimer) return;
  clearInterval(parseElapsedTimer);
  parseElapsedTimer = null;
};

const applyParsedResultToDraft = (data: any) => {
  const info = data?.contract_info || {};
  importDraft.file_name = String(data?.file_name || importDraft.file?.name || '');
  importDraft.title = String(info.contract_title || info.title || (importDraft.file?.name || '').replace(/\.[^.]+$/, ''));
  importDraft.origin_text = String(data?.full_text || '');
  const parsedCategory = String(info.category || '').trim();
  const reservedFlowLabels = new Set(['应收', '应付', '应收应付', '应收合同', '应付合同', '应收应付合同']);
  importDraft.category = reservedFlowLabels.has(parsedCategory) ? '未分类' : (parsedCategory || importDraft.category || '未分类');
  importDraft.project_name = String(info.project_name || '');
  importDraft.party_a = String(info.party_a_name || info.party_a || '');
  importDraft.party_b = String(info.party_b_name || info.party_b || '');
  importDraft.customer_name = String(info.customer_name || info.owner_name || info.party_a_name || info.party_a || '');
  importDraft.start_date = String(info.start_date || '');
  importDraft.end_date = String(info.end_date || '');
  importDraft.part_b_account = String(info.party_b_account_last4 || info.part_b_account || '');
  importDraft.items = (Array.isArray(data?.amount_candidates) ? data.amount_candidates : []).map((x: any) => ({
    amount: Number(x.amount || 0),
    remark: String(x.sentence || x.remark || ''),
    bill_type: String(x.bill_type || '').toLowerCase() === 'receivable' ? 'receivable' : 'payable',
    due_date: String(x.due_date || ''),
    lifecycle_status: String(x.lifecycle_status || 'pending')
  })).filter((x: ContractItem) => x.amount > 0);
};

const cancelParseTask = async (taskId?: string, silent = false) => {
  const id = String(taskId || parseTaskId.value || '');
  if (!id) return;
  try {
    await fetchJson(`/api/v1/contracts/ocr/tasks/${id}/cancel`, { method: 'POST' });
  } catch {
    // Ignore cancellation race (e.g. already completed).
  } finally {
    if (localStorage.getItem(ACTIVE_PARSE_TASK_KEY) === id) {
      localStorage.removeItem(ACTIVE_PARSE_TASK_KEY);
    }
    if (id === parseTaskId.value) {
      setActiveParseTask('');
      parsing.value = false;
      parseProgress.value = 0;
      parseStageText.value = '';
      stopParseElapsed();
      stopParsePolling();
      if (!silent) {
        statusText.value = '已取消合同解析任务';
      }
    }
  }
};

const pollParseTask = async (taskId: string) => {
  if (!taskId) return;
  try {
    const data = await fetchJson(`/api/v1/contracts/ocr/tasks/${taskId}`);
    const status = String(data?.status || 'running');
    parseProgress.value = Math.max(0, Math.min(100, Number(data?.progress || 0)));
    parseStageText.value = String(data?.message || '解析中');

    if (status === 'succeeded') {
      stopParsePolling();
      stopParseElapsed();
      parsing.value = false;
      setActiveParseTask('');
      parseProgress.value = 100;
      const parsedResult = data?.result || {};
      applyParsedResultToDraft(parsedResult);
      const warning = String(parsedResult?.warning || '').trim();
      statusText.value = warning
        ? `解析完成：识别款项 ${importDraft.items.length} 条（${warning}）`
        : `解析完成：识别款项 ${importDraft.items.length} 条`;
      return;
    }

    if (status === 'failed' || status === 'cancelled') {
      stopParsePolling();
      stopParseElapsed();
      parsing.value = false;
      setActiveParseTask('');
      const errText = String(data?.error || data?.message || '上传解析失败');
      statusText.value = status === 'cancelled' ? '解析任务已取消' : errText;
    }
  } catch (err) {
    stopParsePolling();
    stopParseElapsed();
    parsing.value = false;
    setActiveParseTask('');
    statusText.value = `获取解析进度失败：${(err as Error).message}`;
  }
};

const cancelTaskOnPageLeave = () => {
  const id = String(parseTaskId.value || localStorage.getItem(ACTIVE_PARSE_TASK_KEY) || '');
  if (!id) return;
  const cancelUrl = `${apiBase}/api/v1/contracts/ocr/tasks/${id}/cancel`;
  // keepalive retains the CSRF header supplied by the session transport.
  void fetch(cancelUrl, {method:'POST', credentials:'include', keepalive:true}).catch(() => {});
};

const loadContracts = async () => {
  loading.value = true;
  try {
    const qs = new URLSearchParams();
    if (filter.keyword.trim()) qs.set('keyword', filter.keyword.trim());
    if (includeDeleted.value) qs.set('include_deleted', 'true');
    qs.set('limit', '200');
    const data = await fetchJson(`/api/v1/contracts/overview?${qs.toString()}`);
    contracts.value = Array.isArray(data?.rows) ? data.rows : [];
    if (selectedId.value && !contracts.value.some((x) => x.id === selectedId.value)) {
      selectedId.value = 0;
      resetDetail();
    }
  } catch (err) {
    statusText.value = `加载合同失败：${(err as Error).message}`;
  } finally {
    loading.value = false;
  }
};

const resetDetail = () => {
  detail.id = 0;
  detail.title = '';
  detail.project_name = '';
  detail.party_a = '';
  detail.party_b = '';
  detail.customer_name = '';
  detail.part_b_account = '';
  detail.category = '未分类';
  detail.lifecycle_status = 'active';
  detail.flow_type = 'unknown';
  detail.flow_type_label = '未判定';
  detail.start_date = '';
  detail.end_date = '';
  detail.description = '';
  detail.origin_text = '';
  detailItems.value = [];
};

const selectContract = async (id: number) => {
  selectedId.value = id;
  try {
    const data = await fetchJson(`/api/v1/contracts/${id}?include_deleted=true`);
    const c = data?.contract || {};
    detail.id = Number(c.id || 0);
    detail.title = String(c.title || '');
    detail.project_name = String(c.project_name || '');
    detail.party_a = String(c.party_a || '');
    detail.party_b = String(c.party_b || '');
    detail.customer_name = String(c.customer_name || '');
    detail.part_b_account = String(c.part_b_account || '');
    detail.category = String(c.category || '未分类');
    detail.lifecycle_status = String(c.lifecycle_status || 'active');
    detail.flow_type = String(c.flow_type || 'unknown');
    detail.flow_type_label = String(c.flow_type_label || '未判定');
    detail.start_date = String(c.start_date || '');
    detail.end_date = String(c.end_date || '');
    detail.description = String(c.description || '');
    detail.origin_text = String(c.origin_text || '');
    detailItems.value = (Array.isArray(data?.items) ? data.items : [])
      .filter((x: any) => Number(x?.is_deleted || 0) === 0)
      .map((x: any) => ({
        id: Number(x.id || 0),
        amount: Number(x.amount || 0),
        remark: String(x.remark || ''),
        bill_type: String(x.bill_type || 'payable') === 'receivable' ? 'receivable' : 'payable',
        due_date: String(x.due_date || ''),
        lifecycle_status: String(x.lifecycle_status || 'pending'),
        is_finished: Number(x.is_finished || 0)
      }));
  } catch (err) {
    statusText.value = `加载合同详情失败：${(err as Error).message}`;
  }
};

const syncContracts = async () => {
  try {
    const data = await fetchJson('/api/v1/contracts/sync', { method: 'POST' });
    const deletedCount = Number(data?.deleted_count || 0);
    const newCount = Number(data?.new_contract_count || 0);
    syncNotice.value = `同步完成：生命周期结束软删除 ${deletedCount} 条；新增合同 ${newCount} 条。${String(data?.notice || '')}`;
    await loadContracts();
  } catch (err) {
    statusText.value = `合同同步失败：${(err as Error).message}`;
  }
};

const parseUpload = async () => {
  if (!importDraft.file) {
    statusText.value = '请先选择合同文件';
    return;
  }
  if (parsing.value) {
    statusText.value = '正在解析中，请稍候';
    return;
  }
  parsing.value = true;
  startParseElapsed();
  parseProgress.value = 6;
  parseStageText.value = '上传文件并创建任务';
  try {
    const fd = new FormData();
    fd.append('file', importDraft.file);
    fd.append('mode', importDraft.mode);
    fd.append('file_category', importDraft.file_category);
    const task = await fetchJson('/api/v1/contracts/ocr/tasks', { method: 'POST', body: fd });
    const taskId = String(task?.task_id || '');
    if (!taskId) {
      throw new Error('解析任务创建失败：未返回 task_id');
    }

    setActiveParseTask(taskId);
    parseProgress.value = Number(task?.progress || 8);
    parseStageText.value = String(task?.message || '解析任务已创建');
    statusText.value = '解析任务已提交，正在后台处理...';

    stopParsePolling();
    await pollParseTask(taskId);
    if (parseTaskId.value === taskId && parsing.value) {
      parsePollTimer = setInterval(() => {
        void pollParseTask(taskId);
      }, 900);
    }
  } catch (err) {
    statusText.value = `上传解析失败：${(err as Error).message}`;
    parsing.value = false;
    parseProgress.value = 0;
    parseStageText.value = '';
    stopParseElapsed();
    setActiveParseTask('');
  }
};

const createContractFromDraft = async () => {
  if (!importDraft.title.trim()) {
    statusText.value = '合同标题不能为空';
    return;
  }
  saving.value = true;
  try {
    const payload = {
      file_category: importDraft.file_category,
      file_name: importDraft.file_name,
      title: importDraft.title,
      origin_text: importDraft.origin_text,
      category: importDraft.category,
      project_name: importDraft.project_name,
      party_a: importDraft.party_a,
      party_b: importDraft.party_b,
      customer_name: importDraft.customer_name,
      start_date: importDraft.start_date || null,
      end_date: importDraft.end_date || null,
      part_b_account: importDraft.part_b_account,
      items: importDraft.items.filter((x) => Number(x.amount) > 0)
    };
    const data = await fetchJson('/api/v1/contracts/import/confirm', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(payload)
    });
    statusText.value = `合同创建成功：ID ${Number(data?.contract_id || 0)}，款项 ${Number(data?.amount_count || 0)} 条`;
    await loadContracts();
    if (Number(data?.contract_id || 0) > 0) {
      await selectContract(Number(data.contract_id));
    }
  } catch (err) {
    statusText.value = `合同入库失败：${(err as Error).message}`;
  } finally {
    saving.value = false;
  }
};

const parseExistingContract = async () => {
  if (!detail.id) return;
  try {
    const data = await fetchJson(`/api/v1/contracts/${detail.id}/parse`, { method: 'POST' });
    const parsedItems = Array.isArray(data?.items) ? data.items : [];
    if (parsedItems.length > 0) {
      detailItems.value = parsedItems.map((x: any) => ({
        amount: Number(x.amount || 0),
        remark: String(x.remark || ''),
        bill_type: String(x.bill_type || '').toLowerCase() === 'receivable' ? 'receivable' : 'payable',
        due_date: String(x.due_date || ''),
        lifecycle_status: String(x.lifecycle_status || 'pending')
      }));
    }
    statusText.value = `重新解析完成：候选 ${parsedItems.length} 条`;
  } catch (err) {
    statusText.value = `重新解析失败：${(err as Error).message}`;
  }
};

const saveDetail = async () => {
  if (!detail.id) return;
  saving.value = true;
  try {
    await fetchJson(`/api/v1/contracts/${detail.id}`, {
      method: 'PATCH',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        ...detail,
        items: detailItems.value
      })
    });
    statusText.value = '合同修正已保存';
    await loadContracts();
    await selectContract(detail.id);
  } catch (err) {
    statusText.value = `保存失败：${(err as Error).message}`;
  } finally {
    saving.value = false;
  }
};

const classifyDetail = async () => {
  if (!detail.id) return;
  try {
    await fetchJson(`/api/v1/contracts/${detail.id}/classify`, {
      method: 'PATCH',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        category: detail.category,
        lifecycle_status: detail.lifecycle_status,
        start_date: detail.start_date || null,
        end_date: detail.end_date || null
      })
    });
    statusText.value = '分类与生命周期已更新';
    await loadContracts();
  } catch (err) {
    statusText.value = `分类更新失败：${(err as Error).message}`;
  }
};

const softDelete = async () => {
  if (!detail.id) return;
  try {
    await fetchJson(`/api/v1/contracts/${detail.id}`, { method: 'DELETE' });
    statusText.value = '合同已软删除';
    await loadContracts();
    resetDetail();
    selectedId.value = 0;
  } catch (err) {
    statusText.value = `删除失败：${(err as Error).message}`;
  }
};

const addDetailItem = () => {
  detailItems.value.unshift({ amount: 0, remark: '', bill_type: 'payable', due_date: '', lifecycle_status: 'pending' });
};

const addDraftItem = () => {
  importDraft.items.unshift({ amount: 0, remark: '', bill_type: 'payable', due_date: '', lifecycle_status: 'pending' });
};

const openRemarkEditor = (source: RemarkSource, index: number) => {
  const list = source === 'draft' ? importDraft.items : detailItems.value;
  const target = list[index];
  if (!target) return;
  remarkEditor.visible = true;
  remarkEditor.source = source;
  remarkEditor.index = index;
  remarkEditor.text = String(target.remark || '');
};

const closeRemarkEditor = () => {
  remarkEditor.visible = false;
  remarkEditor.index = -1;
  remarkEditor.text = '';
};

const saveRemarkEditor = () => {
  if (remarkEditor.index < 0) {
    closeRemarkEditor();
    return;
  }
  const list = remarkEditor.source === 'draft' ? importDraft.items : detailItems.value;
  if (!list[remarkEditor.index]) {
    closeRemarkEditor();
    return;
  }
  list[remarkEditor.index].remark = String(remarkEditor.text || '').trim();
  closeRemarkEditor();
};

onMounted(async () => {
  const staleTaskId = String(localStorage.getItem(ACTIVE_PARSE_TASK_KEY) || '');
  if (staleTaskId) {
    await cancelParseTask(staleTaskId, true);
  }
  window.addEventListener('beforeunload', cancelTaskOnPageLeave);
  await loadContracts();
});

onBeforeUnmount(() => {
  window.removeEventListener('beforeunload', cancelTaskOnPageLeave);
  stopParsePolling();
  stopParseElapsed();
  if (parseTaskId.value) {
    void cancelParseTask(parseTaskId.value, true);
  }
});
</script>

<template>
  <section class="contract-panel card-section">
    <header class="cp-head">
      <div class="cp-head-main">
        <h4>合同数据管理</h4>
        <p>查询合同与款项，核对解析结果后再确认导入。</p>
      </div>
      <div class="cp-actions">
        <button type="button" class="btn" @click="syncContracts">合同同步</button>
        <button type="button" class="btn" @click="loadContracts">刷新列表</button>
      </div>
    </header>

    <p v-if="syncNotice" class="sync-notice">{{ syncNotice }}</p>
    <p v-if="statusText" class="status-line">{{ statusText }}</p>

    <section class="cp-grid-main">
      <article class="cp-col cp-col-showcase">
        <div class="section-title">合同展示</div>
        <div class="toolbar">
          <input v-model="filter.keyword" class="input" placeholder="搜索合同名/项目/甲乙方" @keyup.enter="loadContracts" />
          <label class="ck"><input v-model="includeDeleted" type="checkbox" @change="loadContracts" />显示已软删除</label>
        </div>
        <div class="contract-card-list">
          <div v-if="loading" class="contract-list-state">加载中...</div>
          <div v-else-if="contracts.length === 0" class="contract-list-state">暂无合同数据</div>
          <template v-else>
            <button
              v-for="row in contracts"
              :key="row.id"
              type="button"
              :class="['contract-card', { active: selectedId === row.id, deleted: Number(row.is_deleted || 0) === 1 }]"
              @click="selectContract(row.id)"
            >
              <div class="contract-card-head">
                <h5>{{ row.title || `合同-${row.id}` }}</h5>
                <span :class="['status-badge', row.lifecycle_status]">{{ row.lifecycle_status }}</span>
              </div>
              <p class="contract-project">{{ row.project_name || '未填写项目名称' }}</p>
              <div class="contract-meta">
                <span>{{ row.category || '未分类' }}</span>
                <span>¥{{ Number(row.contract_amount_total || 0).toLocaleString('zh-CN') }}</span>
              </div>
              <p class="contract-party">{{ row.party_a || '甲方未填' }} · {{ row.party_b || '乙方未填' }}</p>
            </button>
          </template>
        </div>
      </article>

    </section>

    <section class="cp-grid-sub">

      <article class="cp-col">
        <div class="section-title">合同上传与解析</div>
        <div class="form-grid">
          <input aria-label="选择合同文件" type="file" class="input" :disabled="parsing" @change="(e:any)=>importDraft.file=(e.target.files && e.target.files[0]) || null" />
          <select aria-label="解析方式" v-model="importDraft.mode" class="input" :disabled="parsing">
            <option value="pdfplumber">文本提取</option>
            <option value="ocr">OCR识别</option>
            <option value="agent">辅助解析</option>
          </select>
          <button type="button" :class="['btn', 'parse-btn', { parsing: parsing }]" :disabled="parsing" @click="parseUpload">
            {{ parsing ? `解析中 ${parseProgress}%` : '上传并解析' }}
          </button>
        </div>

        <div v-if="parsing" class="parse-progress">
          <div class="parse-progress-head">
            <span>{{ parseStageText || '正在解析合同...' }}</span>
            <strong>{{ parseProgress }}%</strong>
          </div>
          <div class="parse-progress-meta">已用时 {{ parseElapsedText }}</div>
          <div class="parse-progress-track">
            <div class="parse-progress-fill" :style="{ width: `${parseProgress}%` }"></div>
          </div>
        </div>

        <div class="form-grid three form-grid-tight">
          <input v-model="importDraft.title" class="input" placeholder="合同标题" />
          <input v-model="importDraft.project_name" class="input" placeholder="项目名称" />
          <input v-model="importDraft.category" class="input" placeholder="合同类别" />
        </div>
        <div class="form-grid two form-grid-tight">
          <input v-model="importDraft.party_a" class="input" placeholder="甲方" />
          <input v-model="importDraft.party_b" class="input" placeholder="乙方" />
          <input v-model="importDraft.customer_name" class="input" placeholder="负责人" />
          <input v-model="importDraft.part_b_account" class="input" placeholder="乙方账户尾号" />
          <label>开始日期<input v-model="importDraft.start_date" class="input" type="date" /></label>
          <label>结束日期<input v-model="importDraft.end_date" class="input" type="date" /></label>
        </div>

        <div class="list-head">
          <span>解析款项 {{ importDraft.items.length }} 条</span>
          <button type="button" class="btn small" @click="addDraftItem">新增条目</button>
        </div>
        <div class="item-list">
          <div v-for="(item, idx) in importDraft.items" :key="`draft_${idx}`" class="item-row">
            <div class="item-mini">
              <input aria-label="款项金额" v-model.number="item.amount" class="input item-amount" type="number" min="0" step="0.01" />
              <select aria-label="款项类型" v-model="item.bill_type" :class="['input', 'item-type', item.bill_type === 'receivable' ? 'bill-receivable' : 'bill-payable']">
                <option value="payable">应付</option>
                <option value="receivable">应收</option>
              </select>
              <input aria-label="款项到期日" v-model="item.due_date" class="input item-due" type="date" />
            </div>
            <button
              type="button"
              class="item-remark-trigger"
              :title="item.remark || '点击编辑说明'"
              @click="openRemarkEditor('draft', idx)"
            >
              {{ item.remark || '点击编辑说明' }}
            </button>
            <button type="button" class="btn danger item-remove" @click="importDraft.items.splice(idx, 1)">删除</button>
          </div>
        </div>

        <button type="button" class="btn primary" :disabled="saving" @click="createContractFromDraft">创建合同</button>
      </article>

      <article class="cp-col">
        <div class="section-title">合同修正与软删除</div>
        <div v-if="!selectedRow" class="empty">请选择左侧合同后编辑</div>
        <div v-else>
          <div class="form-grid two">
            <input v-model="detail.title" class="input" placeholder="合同标题" />
            <input v-model="detail.category" class="input" placeholder="分类" />
            <input v-model="detail.project_name" class="input" placeholder="项目名称" />
            <select aria-label="合同生命周期" v-model="detail.lifecycle_status" class="input">
              <option value="active">执行中</option>
              <option value="ended">已结束</option>
              <option value="paused">已暂停</option>
            </select>
            <input :value="detail.flow_type_label || '未判定'" class="input" placeholder="款项属性(自动)" readonly />
            <input v-model="detail.party_a" class="input" placeholder="甲方" />
            <input v-model="detail.party_b" class="input" placeholder="乙方" />
            <input v-model="detail.customer_name" class="input" placeholder="负责人" />
            <input v-model="detail.part_b_account" class="input" placeholder="乙方账户尾号" />
            <label>开始日期<input v-model="detail.start_date" class="input" type="date" /></label>
            <label>结束日期<input v-model="detail.end_date" class="input" type="date" /></label>
          </div>

          <div class="item-list">
            <div v-for="(item, idx) in detailItems" :key="`detail_${idx}`" class="item-row">
              <div class="item-mini">
                <input aria-label="款项金额" v-model.number="item.amount" class="input item-amount" type="number" min="0" step="0.01" />
                <select aria-label="款项类型" v-model="item.bill_type" :class="['input', 'item-type', item.bill_type === 'receivable' ? 'bill-receivable' : 'bill-payable']">
                  <option value="payable">应付</option>
                  <option value="receivable">应收</option>
                </select>
                <input aria-label="款项到期日" v-model="item.due_date" class="input item-due" type="date" />
              </div>
              <button
                type="button"
                class="item-remark-trigger"
                :title="item.remark || '点击编辑说明'"
                @click="openRemarkEditor('detail', idx)"
              >
                {{ item.remark || '点击编辑说明' }}
              </button>
              <button type="button" class="btn danger item-remove" @click="detailItems.splice(idx, 1)">删除</button>
            </div>
          </div>

          <div class="row-actions">
            <button type="button" class="btn primary" :disabled="saving" @click="saveDetail">保存修正</button>
            <button type="button" class="btn" @click="addDetailItem">新增款项</button>
            <button type="button" class="btn danger" @click="softDelete">软删除合同</button>
          </div>
        </div>
      </article>
    </section>

    <div v-if="remarkEditor.visible" class="remark-modal-mask" @click="closeRemarkEditor">
      <div class="remark-modal-card" @click.stop>
        <div class="remark-modal-head">编辑款项说明</div>
        <textarea
          v-model="remarkEditor.text"
          class="remark-modal-textarea"
          placeholder="请输入更完整的款项说明"
          rows="6"
        ></textarea>
        <div class="remark-modal-actions">
          <button type="button" class="btn" @click="closeRemarkEditor">取消</button>
          <button type="button" class="btn primary" @click="saveRemarkEditor">保存说明</button>
        </div>
      </div>
    </div>
  </section>
</template>

<style scoped>
.contract-panel {
  margin-top: 14px;
  border-radius: 4px;
  background: #f7f8fa;
  border: 1px solid #e5e6eb;
  padding: 18px;
}

.cp-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 18px;
  padding-bottom: 10px;
  border-bottom: 1px solid #e5e6eb;
}

.cp-head-main {
  max-width: 760px;
}

.cp-head h4 {
  margin: 0;
  font-size: 1.16rem;
  color: #1d2129;
  letter-spacing: 0.2px;
}

.cp-head p {
  margin-top: 6px;
  color: #86909c;
  font-size: 0.88rem;
  line-height: 1.55;
}

.cp-actions {
  display: flex;
  gap: 12px;
  flex-wrap: wrap;
}

.sync-notice,
.status-line {
  margin: 14px 0 0;
  padding: 9px 12px;
  border-radius: 4px;
  font-size: 0.84rem;
  color: #4e5969;
  background: #f2f7ff;
  border: 1px solid #e8f3ff;
}

.cp-grid-main {
  margin-top: 16px;
  display: grid;
  grid-template-columns: 1fr;
  gap: 16px;
  align-items: stretch;
}

.cp-grid-sub {
  margin-top: 16px;
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 16px;
  align-items: stretch;
}

.cp-col {
  border: 1px solid #e5e6eb;
  border-radius: 4px;
  background: #fff;
  padding: 16px;
  min-height: 520px;
  display: flex;
  flex-direction: column;
  gap: 12px;
  box-shadow: 0 4px 14px rgba(15, 23, 42, 0.04);
}

.cp-col-showcase {
  min-height: 500px;
}

.section-title {
  font-size: 0.95rem;
  font-weight: 700;
  color: #1d2129;
  margin-bottom: 4px;
}

.toolbar {
  display: flex;
  gap: 12px;
  align-items: center;
  margin-bottom: 4px;
}

.ck {
  font-size: 0.8rem;
  color: #86909c;
  white-space: nowrap;
}

.input {
  width: 100%;
  border: 1px solid #c9cdd4;
  border-radius: 10px;
  background: #fff;
  color: #4e5969;
  padding: 9px 11px;
  font-size: 0.83rem;
  line-height: 1.35;
  transition: border-color 0.16s ease, box-shadow 0.16s ease;
}

.input:focus {
  outline: none;
  border-color: #165dff;
  box-shadow: 0 0 0 3px rgba(29, 78, 216, 0.15);
}

.btn {
  border: 1px solid #c9cdd4;
  border-radius: 10px;
  background: #fff;
  color: #4e5969;
  padding: 8px 13px;
  font-size: 0.82rem;
  font-weight: 500;
  cursor: pointer;
  white-space: nowrap;
  transition: all 0.16s ease;
}

.btn:hover {
  background: #f7f8fa;
  border-color: #86909c;
}

.btn.primary {
  background: #165dff;
  border-color: #165dff;
  color: #fff;
}

.btn.primary:hover {
  background: #0e42d2;
  border-color: #0e42d2;
}

.btn.small {
  padding: 6px 10px;
  font-size: 0.78rem;
}

.parse-btn.parsing,
.parse-btn.parsing:hover {
  background: #0e42d2;
  border-color: #0e42d2;
  color: #fff;
  cursor: not-allowed;
}

.btn.danger {
  border-color: #bedaff;
  color: #165dff;
  background: #fff;
}

.btn.danger:hover {
  background: #ffefef;
}

.table-wrap {
  flex: 1;
  min-height: 0;
  overflow: auto;
}

.contract-card-list {
  height: 420px;
  min-height: 420px;
  max-height: 420px;
  border: 1px solid #e5e6eb;
  border-radius: 4px;
  background: #f7f8fa;
  padding: 8px;
  overflow: auto;
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  align-content: start;
  gap: 10px;
}

.contract-list-state {
  grid-column: 1 / -1;
  border: 1px dashed #c9cdd4;
  border-radius: 4px;
  background: #fff;
  color: #86909c;
  font-size: 0.83rem;
  text-align: center;
  padding: 14px 10px;
}

.contract-card {
  width: 100%;
  text-align: left;
  border: 1px solid #e5e6eb;
  border-radius: 4px;
  background: #ffffff;
  padding: 11px 12px;
  display: grid;
  gap: 7px;
  cursor: pointer;
  transition: all 0.16s ease;
}

.contract-card:hover {
  border-color: #94bfff;
  box-shadow: 0 6px 14px rgba(29, 78, 216, 0.08);
  transform: translateY(-1px);
}

.contract-card.active {
  border-color: #165dff;
  background: #f2f7ff;
  box-shadow: 0 6px 14px rgba(29, 78, 216, 0.14);
}

.contract-card.deleted {
  opacity: 0.66;
}

.contract-card-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
}

.contract-card-head h5 {
  margin: 0;
  font-size: 0.88rem;
  line-height: 1.4;
  color: #1d2129;
  font-weight: 800;
}

.status-badge {
  border-radius: 999px;
  padding: 2px 8px;
  font-size: 0.72rem;
  line-height: 1.5;
  border: 1px solid #bedaff;
  color: #165dff;
  background: #f2f7ff;
  flex-shrink: 0;
}

.status-badge.active {
  border-color: #94bfff;
  color: #165dff;
  background: #e8f3ff;
}

.status-badge.ended {
  border-color: #c9cdd4;
  color: #86909c;
  background: #f7f8fa;
}

.status-badge.paused {
  border-color: #c9cdd4;
  color: #86909c;
  background: #f7f8fa;
}

.contract-project,
.contract-party {
  margin: 0;
  color: #86909c;
  font-size: 0.78rem;
  line-height: 1.45;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.contract-project {
  color: #4e5969;
  font-weight: 600;
}

.contract-party {
  color: #86909c;
}

.contract-meta {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 10px;
  color: #4e5969;
  font-size: 0.77rem;
  font-weight: 600;
}

.table {
  width: 100%;
  border-collapse: collapse;
  font-size: 0.78rem;
}

.table th,
.table td {
  text-align: left;
  padding: 7px 8px;
  border-bottom: 1px solid #f7f8fa;
}

.table tr.active td {
  background: #f7f8fa;
}

.form-grid {
  display: grid;
  grid-template-columns: 1fr 1fr auto;
  gap: 11px;
}

.form-grid.two {
  grid-template-columns: repeat(2, minmax(0, 1fr));
  margin-top: 3px;
}

.form-grid.three {
  grid-template-columns: repeat(3, minmax(0, 1fr));
  margin-top: 3px;
}

.form-grid-tight {
  gap: 9px;
}

.list-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  font-size: 0.83rem;
  color: #4e5969;
  margin-top: 4px;
}

.parse-progress {
  border: 1px solid #e8f3ff;
  border-radius: 4px;
  background: #f2f7ff;
  padding: 8px 10px;
}

.parse-progress-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  color: #4e5969;
  font-size: 0.8rem;
  margin-bottom: 4px;
}

.parse-progress-meta {
  color: #86909c;
  font-size: 0.76rem;
  margin-bottom: 6px;
}

.parse-progress-track {
  height: 8px;
  border-radius: 999px;
  background: #e8f3ff;
  overflow: hidden;
}

.parse-progress-fill {
  height: 100%;
  width: 0;
  border-radius: inherit;
  background: var(--arco-primary);
  transition: width 0.3s ease;
}

.item-list {
  min-height: 130px;
  max-height: 268px;
  overflow: auto;
  display: grid;
  gap: 8px;
  padding: 10px;
  margin-top: 8px;
  border: 1px solid #e5e6eb;
  border-radius: 4px;
  background: #f7f8fa;
}

.item-row {
  display: grid;
  grid-template-columns: 292px 1fr 66px;
  gap: 8px;
  align-items: center;
}

.item-mini {
  display: grid;
  grid-template-columns: 86px 72px 118px;
  gap: 8px;
}

.item-amount,
.item-type,
.item-due {
  min-width: 0;
  height: 40px;
  background: #ffffff;
}

.item-amount {
  appearance: textfield;
}

.item-amount::-webkit-outer-spin-button,
.item-amount::-webkit-inner-spin-button {
  -webkit-appearance: none;
  margin: 0;
}

.item-type {
  appearance: none;
  -webkit-appearance: none;
  -moz-appearance: none;
  background-image: none;
  padding-left: 10px;
  padding-right: 10px;
  text-align: center;
  text-align-last: center;
  font-size: 0.83rem;
  font-weight: 500;
}

.item-type.bill-receivable {
  color: #165dff;
}

.item-type.bill-payable {
  color: #165dff;
}

.item-remark-trigger {
  min-width: 0;
  width: 100%;
  height: 40px;
  border: 1px solid #c9cdd4;
  border-radius: 10px;
  background: #ffffff;
  color: #4e5969;
  text-align: left;
  padding: 0 9px;
  font-size: 0.8rem;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  cursor: pointer;
}

.item-remark-trigger:hover {
  border-color: #165dff;
  background: #f2f7ff;
}

.item-remove {
  height: 40px;
  padding: 0 11px;
  border-radius: 9px;
}

.remark-modal-mask {
  position: fixed;
  inset: 0;
  background: rgba(17, 28, 48, 0.36);
  display: flex;
  align-items: center;
  justify-content: center;
  z-index: 90;
  padding: 16px;
}

.remark-modal-card {
  width: min(720px, 100%);
  border-radius: 4px;
  border: 1px solid #e5e6eb;
  background: #ffffff;
  box-shadow: 0 14px 40px rgba(18, 37, 71, 0.2);
  padding: 14px;
  display: grid;
  gap: 10px;
}

.remark-modal-head {
  font-size: 0.94rem;
  font-weight: 700;
  color: #1d2129;
}

.remark-modal-textarea {
  width: 100%;
  min-height: 140px;
  border: 1px solid #c9cdd4;
  border-radius: 10px;
  background: #ffffff;
  color: #4e5969;
  padding: 10px 11px;
  font-size: 0.84rem;
  line-height: 1.5;
  resize: vertical;
  outline: none;
}

.remark-modal-textarea:focus {
  border-color: #165dff;
  box-shadow: 0 0 0 3px rgba(29, 78, 216, 0.15);
}

.remark-modal-actions {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
}

.row-actions {
  display: flex;
  gap: 10px;
  flex-wrap: wrap;
  margin-top: 10px;
}

.empty {
  padding: 20px;
  text-align: center;
  color: #86909c;
  font-size: 0.84rem;
  border: 1px dashed #c9cdd4;
  border-radius: 4px;
  background: #fff;
}

/* modern clear override */
.contract-panel {
  background: #ffffff;
  border-color: #e5e6eb;
}

.cp-head {
  border-bottom-color: #e5e6eb;
}

.cp-head h4,
.section-title,
.contract-card-head h5,
.remark-modal-head {
  color: #4e5969;
}

.cp-head p,
.ck,
.contract-project,
.contract-party,
.list-head,
.parse-progress-meta,
.empty {
  color: #86909c;
}

.sync-notice,
.status-line,
.parse-progress {
  background: #f7f8fa;
  border-color: #bedaff;
  color: #0e42d2;
}

.cp-col,
.contract-card-list,
.item-list,
.remark-modal-card,
.contract-card,
.contract-list-state,
.item-remark-trigger,
.remark-modal-textarea,
.input,
.btn {
  background: #ffffff;
  border-color: #e5e6eb;
  color: #4e5969;
}

.input:focus,
.remark-modal-textarea:focus,
.item-remark-trigger:hover,
.btn:hover,
.contract-card:hover {
  border-color: #165dff;
  box-shadow: 0 0 0 3px rgba(22, 93, 255, 0.14);
}

.contract-card.active {
  border-color: #165dff;
  background: rgba(22, 93, 255, 0.12);
}

.status-badge,
.status-badge.active,
.status-badge.ended,
.status-badge.paused {
  border-color: rgba(22, 93, 255, 0.35);
  color: #0e42d2;
  background: rgba(22, 93, 255, 0.12);
}

.btn.primary {
  background: var(--arco-primary);
  border-color: #165dff;
  color: #ffffff;
}

.btn.primary:hover {
  background: var(--arco-primary-hover);
  border-color: #0e42d2;
}

.parse-btn.parsing,
.parse-btn.parsing:hover {
  background: #0e42d2;
  border-color: #0e42d2;
  color: #ffffff;
}

.item-type.bill-receivable {
  color: #ef4444;
}

.item-type.bill-payable {
  color: #10b981;
}

@media (max-width: 1560px) {
  .cp-grid-sub {
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 14px;
  }

  .cp-col {
    min-height: 460px;
  }

  .contract-card-list {
    height: 340px;
    min-height: 340px;
    max-height: 340px;
  }
}

@media (max-width: 1320px) {
  .cp-grid-sub {
    grid-template-columns: 1fr;
  }

  .cp-col {
    min-height: 420px;
  }

  .cp-head {
    flex-direction: column;
    gap: 12px;
  }

  .toolbar {
    flex-wrap: wrap;
  }

  .form-grid {
    grid-template-columns: 1fr;
  }

  .form-grid.two {
    grid-template-columns: 1fr;
  }

  .form-grid.three {
    grid-template-columns: 1fr;
  }

  .item-row {
    grid-template-columns: 1fr;
  }

  .item-mini {
    grid-template-columns: 1fr 1fr 1fr;
  }

  .item-remove {
    width: 100%;
  }

  .contract-panel {
    padding: 14px;
  }

  .contract-card-list {
    grid-template-columns: 1fr;
  }
}

@media (max-width: 900px) {
  .contract-panel {
    margin-top: 10px;
    border-radius: 12px;
    padding: 12px;
  }

  .cp-col {
    padding: 12px;
  }

  .cp-actions {
    width: 100%;
  }

  .cp-actions .btn {
    flex: 1;
    text-align: center;
  }

  .remark-modal-card {
    padding: 12px;
  }

  .item-mini {
    grid-template-columns: 1fr;
  }
}
</style>
