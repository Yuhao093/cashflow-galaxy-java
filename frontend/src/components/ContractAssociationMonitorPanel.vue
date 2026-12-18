<script setup lang="ts">
import { computed, nextTick, onMounted, ref, watch } from 'vue';
import { useRoute } from 'vue-router';

type AlertSummary = {
  alert_count: number;
  high_risk_count: number;
  payable_due_total: number;
  receivable_due_total: number;
  total_balance: number;
  reserve_need: number;
  dispatch_gap: number;
};

type ContractAlert = {
  bill_id: number;
  contract_id: number;
  contract_title: string;
  direction: 'payable' | 'receivable' | string;
  priority: string;
  pending_amount: number;
  due_date?: string;
  due_in_days: number;
  alert_level: 'high' | 'medium' | 'low' | string;
  reminder_needed: boolean;
  reminder_stage: string;
  owner_name: string;
  recommendation: string;
  remark?: string;
};

type MatchSms = {
  id: number;
  tx_date: string;
  bank_name: string;
  account_tail: string;
  direction: 'in' | 'out' | string;
  amount: number;
  description: string;
};

type MatchCandidate = {
  id: number;
  bank_name: string;
  account_tail: string;
  direction: 'in' | 'out' | string;
  amount: number;
  tx_date: string;
  description: string;
};

type MatchBill = {
  bill_id: number;
  contract_id: number;
  contract_title: string;
  part_b_account: string;
  amount: number;
  direction: string;
  remark: string;
  due_date?: string;
  lifecycle_status?: string;
};

type MatchRow = {
  bill: MatchBill;
  candidate_count: number;
  candidates: MatchCandidate[];
};

type ContractOverviewRow = {
  id: number;
  title: string;
  project_name: string;
  party_a: string;
  party_b: string;
  contract_amount_total: number;
  payable_total: number;
  receivable_total: number;
  item_count: number;
};

type ContractBillItem = {
  id: number;
  contract_id: number;
  amount: number;
  remark: string;
  bill_type: 'receivable' | 'payable' | string;
  is_finished: number;
  description: string;
};

const apiBase = (import.meta.env.VITE_API_BASE ?? '').replace(/\/$/, '');
const route = useRoute();

const loadingAlerts = ref(false);
const loadingMatches = ref(false);
const confirming = ref(false);
const demoMatching = ref(false);
const statusText = ref('');
const statusKind = ref<'ok' | 'err' | ''>('');

const tolerance = ref(0.01);
let toleranceTimer: number | null = null;
const alertsSummary = ref<AlertSummary | null>(null);
const alerts = ref<ContractAlert[]>([]);
const matchRows = ref<MatchRow[]>([]);

const selectedSmsId = ref(0);
const selectedBillId = ref(0);
const selectedContractId = ref(0);
const focusedBillId = ref(0);

const contractKeyword = ref('');
const contractsLoading = ref(false);
const contractDetailLoading = ref(false);
const contractsTotal = ref(0);
const contractRows = ref<ContractOverviewRow[]>([]);
const contractDetail = ref<Record<string, any> | null>(null);
const contractItems = ref<ContractBillItem[]>([]);

const alertsEndpointCandidates = [
  '/api/v1/contracts-monitor/alerts',
  '/api/v1/contracts/alerts',
];

const matchCandidatesEndpointCandidates = [
  '/api/v1/contracts-monitor/match/bill-candidates',
  '/api/v1/contracts/match/bill-candidates',
  '/api/v1/contracts-monitor/match/candidates',
  '/api/v1/contracts/match/candidates',
];

const matchConfirmEndpointCandidates = [
  '/api/v1/contracts-monitor/match/confirm',
  '/api/v1/contracts/match/confirm',
];

const fmtMoney = (v: number): string => {
  const n = Number(v || 0);
  return `¥${n.toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`;
};

const esc = (s: string): string => String(s || '');

const dueText = (days: number): string => {
  const d = Number(days || 0);
  if (d < 0) return `逾期 ${Math.abs(d)} 天`;
  if (d === 0) return '今日到期';
  return `${d} 天后到期`;
};

const levelText = (level: string): string => {
  if (level === 'high') return '高';
  if (level === 'medium') return '中';
  return '低';
};

const flattenErrorLike = (value: unknown): string => {
  if (value == null) return '';
  if (typeof value === 'string') return value;
  if (typeof value === 'number' || typeof value === 'boolean') return String(value);
  if (Array.isArray(value)) {
    return value
      .map((item) => flattenErrorLike(item))
      .filter(Boolean)
      .join('；');
  }

  if (typeof value === 'object') {
    const obj = value as Record<string, unknown>;

    const preferred = [obj.message, obj.msg, obj.detail, obj.error]
      .map((x) => flattenErrorLike(x))
      .filter(Boolean)
      .join('；');
    if (preferred) return preferred;

    if (Array.isArray(obj.errors)) {
      const joined = obj.errors
        .map((x) => flattenErrorLike(x))
        .filter(Boolean)
        .join('；');
      if (joined) return joined;
    }

    const parts = Object.entries(obj)
      .map(([k, v]) => {
        const text = flattenErrorLike(v);
        return text ? `${k}: ${text}` : '';
      })
      .filter(Boolean);
    if (parts.length) return parts.join('；');

    try {
      return JSON.stringify(obj);
    } catch {
      return String(obj);
    }
  }

  return String(value);
};

const toErrorMessage = (err: unknown, fallback = '未知错误'): string => {
  if (err instanceof Error) {
    const msg = flattenErrorLike(err.message);
    return msg || fallback;
  }
  const msg = flattenErrorLike(err);
  return msg || fallback;
};

const shouldTryFallback = (message: string): boolean => {
  const msg = String(message || '').toLowerCase();
  return (
    msg.includes('404')
    || msg.includes('not found')
    || msg.includes('valid integer')
    || msg.includes('unable to parse string as an integer')
  );
};

const fetchJsonWithFallback = async (urls: string[], options: RequestInit = {}) => {
  let lastError: unknown = null;
  for (let i = 0; i < urls.length; i += 1) {
    const url = urls[i];
    try {
      return await fetchJson(url, options);
    } catch (err) {
      lastError = err;
      const message = toErrorMessage(err);
      const hasNext = i < urls.length - 1;
      if (!hasNext || !shouldTryFallback(message)) {
        throw err;
      }
    }
  }
  throw lastError instanceof Error ? lastError : new Error('接口调用失败');
};

const fetchJson = async (url: string, options: RequestInit = {}) => {
  const res = await fetch(`${apiBase}${url}`, {
    credentials: 'include',
    ...options
  });
  const json = await res.json().catch(() => ({}));
  if (!res.ok) {
    const message = flattenErrorLike(json?.detail)
      || flattenErrorLike(json?.message)
      || flattenErrorLike(json?.msg)
      || `请求失败(${res.status})`;
    throw new Error(message);
  }
  if (json?.code !== 0) {
    const message = flattenErrorLike(json?.message)
      || flattenErrorLike(json?.msg)
      || flattenErrorLike(json?.detail)
      || '接口返回异常';
    throw new Error(message);
  }
  return json?.data ?? {};
};

const setStatus = (text: string, kind: 'ok' | 'err' | '' = ''): void => {
  statusText.value = text;
  statusKind.value = kind;
};

const currentMatchRow = computed(() => {
  return matchRows.value.find((x) => Number(x?.bill?.bill_id || 0) === Number(selectedBillId.value)) || null;
});

const payableReminderRows = computed(() => {
  return alerts.value
    .filter((x) => x.direction === 'payable' && x.reminder_needed)
    .sort((a, b) => Number(a.due_in_days || 0) - Number(b.due_in_days || 0))
    .slice(0, 10);
});

const amountMismatchRows = computed(() => {
  return matchRows.value.filter((x) => Number(x.candidate_count || 0) === 0).slice(0, 12);
});

const selectedCandidates = computed(() => {
  return Array.isArray(currentMatchRow.value?.candidates) ? currentMatchRow.value.candidates : [];
});

const activeContract = computed(() => {
  return contractRows.value.find((x) => Number(x.id || 0) === Number(selectedContractId.value)) || null;
});

const contractMeta = computed(() => {
  const c = contractDetail.value || {};
  const parts = [
    c.project_name ? `项目：${c.project_name}` : '',
    c.party_a ? `甲方：${c.party_a}` : '',
    c.party_b ? `乙方：${c.party_b}` : '',
    c.part_b_account ? `乙方账户：${c.part_b_account}` : '',
  ].filter(Boolean);
  return parts.join(' ｜ ');
});

const billTypeText = (type: string): string => {
  if (type === 'receivable') return '应收';
  if (type === 'payable') return '应付';
  return '待识别';
};

const billStatusText = (value: number): string => {
  return Number(value || 0) === 1 ? '已交付' : '未交付';
};

const isFocusedBill = (billId: number): boolean => {
  return Number(focusedBillId.value || 0) > 0 && Number(focusedBillId.value) === Number(billId || 0);
};

const loadAlerts = async (): Promise<void> => {
  loadingAlerts.value = true;
  try {
    const query = '?horizon_days=15&daily_requirement=300000&min_reserve_ratio=0.3';
    const data = await fetchJsonWithFallback(alertsEndpointCandidates.map((x) => `${x}${query}`));
    alertsSummary.value = (data?.summary || null) as AlertSummary | null;
    alerts.value = Array.isArray(data?.alerts) ? data.alerts : [];
  } finally {
    loadingAlerts.value = false;
  }
};

const loadMatchCandidates = async (): Promise<void> => {
  loadingMatches.value = true;
  try {
    const qs = new URLSearchParams();
    qs.set('limit', '80');
    qs.set('offset', '0');
    qs.set('amount_tolerance', String(Number(tolerance.value || 0.01)));
    const data = await fetchJsonWithFallback(
      matchCandidatesEndpointCandidates.map((x) => `${x}?${qs.toString()}`)
    );
    demoMatching.value = false;
    const rows = Array.isArray(data?.rows) ? data.rows : [];
    if (rows.length > 0) {
      matchRows.value = rows;
    } else {
      demoMatching.value = true;
      matchRows.value = [];
      setStatus('当前数据库暂无可匹配候选，可先在合同管理中导入或确认模拟数据', 'ok');
    }

    const hasCurrent = matchRows.value.some((x) => Number(x?.bill?.bill_id || 0) === Number(selectedBillId.value));
    if (!hasCurrent) {
      selectedBillId.value = Number(matchRows.value[0]?.bill?.bill_id || 0);
      selectedSmsId.value = 0;
    }
  } finally {
    loadingMatches.value = false;
  }
};

const loadContractOverview = async (): Promise<void> => {
  contractsLoading.value = true;
  try {
    const qs = new URLSearchParams();
    qs.set('limit', '80');
    qs.set('offset', '0');
    if (String(contractKeyword.value || '').trim()) {
      qs.set('keyword', String(contractKeyword.value || '').trim());
    }
    const data = await fetchJson(`/api/v1/contracts/overview?${qs.toString()}`);
    contractsTotal.value = Number(data?.total || 0);
    contractRows.value = Array.isArray(data?.rows) ? data.rows : [];

    if (!contractRows.value.length) {
      selectedContractId.value = 0;
      contractDetail.value = null;
      contractItems.value = [];
      return;
    }

    const inList = contractRows.value.some((x) => Number(x.id || 0) === Number(selectedContractId.value || 0));
    if (!inList) {
      selectedContractId.value = Number(contractRows.value[0]?.id || 0);
    }
  } finally {
    contractsLoading.value = false;
  }
};

const scrollFocusedBillIntoView = async (): Promise<void> => {
  const billId = Number(focusedBillId.value || 0);
  if (!billId) return;
  await nextTick();
  const node = document.querySelector(`[data-ca-bill-id="${billId}"]`) as HTMLElement | null;
  if (!node) return;
  node.scrollIntoView({ behavior: 'smooth', block: 'center' });
};

const loadContractDetail = async (contractId: number): Promise<void> => {
  const id = Number(contractId || 0);
  if (!id) return;

  contractDetailLoading.value = true;
  try {
    const data = await fetchJson(`/api/v1/contracts/${id}`);
    contractDetail.value = (data?.contract || null) as Record<string, any> | null;
    const rows = Array.isArray(data?.items) ? data.items : [];
    contractItems.value = rows as ContractBillItem[];
    await scrollFocusedBillIntoView();
  } finally {
    contractDetailLoading.value = false;
  }
};

const chooseContract = async (contractId: number): Promise<void> => {
  const id = Number(contractId || 0);
  if (!id) return;
  selectedContractId.value = id;
  await loadContractDetail(id);
};

const runContractSearch = async (): Promise<void> => {
  await loadContractOverview();
  if (selectedContractId.value) {
    await loadContractDetail(selectedContractId.value);
  }
};

const applyRouteFocus = async (): Promise<void> => {
  const contractId = Number(route.query.contract_id || 0);
  const billId = Number(route.query.bill_id || 0);

  if (billId > 0) {
    focusedBillId.value = billId;
  }

  if (contractId > 0) {
    selectedContractId.value = contractId;
  }
};

const refreshAll = async (): Promise<void> => {
  try {
    setStatus('加载中...');
    await Promise.all([loadAlerts(), loadMatchCandidates(), loadContractOverview()]);
    if (selectedContractId.value) {
      await loadContractDetail(selectedContractId.value);
    }
    setStatus('已刷新合同关联监测数据', 'ok');
  } catch (err) {
    setStatus(`加载失败：${toErrorMessage(err)}`, 'err');
  }
};

const chooseBill = (billId: number): void => {
  selectedBillId.value = Number(billId || 0);
  selectedSmsId.value = 0;
};

const chooseSms = (smsId: number): void => {
  selectedSmsId.value = Number(smsId || 0);
};

const confirmMatch = async (): Promise<void> => {
  if (demoMatching.value) {
    setStatus('当前为虚拟样例数据，无法执行确认匹配。请先准备真实未匹配款项与短信。', 'err');
    return;
  }
  const messageId = Number(selectedSmsId.value || 0);
  const billId = Number(selectedBillId.value || 0);
  if (!messageId || !billId) {
    setStatus('请先选择短信与候选款项', 'err');
    return;
  }

  confirming.value = true;
  try {
    setStatus('正在确认匹配...');
    await fetchJsonWithFallback(matchConfirmEndpointCandidates, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ message_id: messageId, bill_id: billId })
    });
    setStatus(`匹配成功：短信 ${messageId} -> 款项 ${billId}`, 'ok');
    await Promise.all([loadMatchCandidates(), loadAlerts()]);
  } catch (err) {
    setStatus(`匹配失败：${toErrorMessage(err)}`, 'err');
  } finally {
    confirming.value = false;
  }
};

onMounted(async () => {
  await applyRouteFocus();
  await refreshAll();
});

watch(
  () => tolerance.value,
  (next) => {
    const safe = Number.isFinite(Number(next)) ? Math.max(0, Number(next)) : 0;
    tolerance.value = safe;
    if (toleranceTimer) {
      window.clearTimeout(toleranceTimer);
      toleranceTimer = null;
    }
    toleranceTimer = window.setTimeout(async () => {
      try {
        await loadMatchCandidates();
        setStatus(`已按容差 ${safe.toFixed(2)} 元更新候选匹配`, 'ok');
      } catch (err) {
        setStatus(`容差更新失败：${toErrorMessage(err)}`, 'err');
      }
    }, 260);
  }
);

watch(
  () => [route.query.contract_id, route.query.bill_id],
  async () => {
    await applyRouteFocus();
    if (selectedContractId.value) {
      await loadContractDetail(selectedContractId.value);
    }
  }
);
</script>

<template>
  <section class="ca-panel-root">
    <section class="ca-panel">
      <div class="ca-head">
        <div>
          <p class="eyebrow">监测体系建设</p>
          <h3>合同关联监测</h3>
        </div>
        <div class="ca-actions">
          <label class="ca-inline">
            容差(元)
            <input v-model.number="tolerance" class="ca-input" type="number" min="0" max="1" step="0.01" />
          </label>
          <button type="button" class="ca-btn" @click="refreshAll" :disabled="loadingAlerts || loadingMatches">刷新</button>
        </div>
      </div>

      <div class="ca-kpis">
        <article class="ca-kpi">
          <span>提醒总数</span>
          <strong>{{ Number(alertsSummary?.alert_count || 0) }}</strong>
        </article>
        <article class="ca-kpi">
          <span>高风险</span>
          <strong>{{ Number(alertsSummary?.high_risk_count || 0) }}</strong>
        </article>
        <article class="ca-kpi">
          <span>应付到期</span>
          <strong>{{ fmtMoney(Number(alertsSummary?.payable_due_total || 0)) }}</strong>
        </article>
        <article class="ca-kpi">
          <span>应收到期</span>
          <strong>{{ fmtMoney(Number(alertsSummary?.receivable_due_total || 0)) }}</strong>
        </article>
      </div>

      <div class="ca-grid">
        <article class="ca-card ca-card-fixed">
          <div class="ca-card-head">
            <h4>合同条款需付款节点自动提醒</h4>
            <span class="ca-chip">{{ payableReminderRows.length }} 条</span>
          </div>
          <div class="ca-list ca-list-scroll" v-if="!loadingAlerts">
            <div v-if="!payableReminderRows.length" class="ca-empty">当前无到期付款提醒</div>
            <div v-for="row in payableReminderRows" :key="`pay_${row.bill_id}`" class="ca-row">
              <div class="ca-row-main">
                <div class="ca-row-title">{{ esc(row.contract_title) || `合同-${row.contract_id}` }}</div>
                <div class="ca-row-sub">{{ dueText(Number(row.due_in_days || 0)) }} · {{ fmtMoney(Number(row.pending_amount || 0)) }}</div>
              </div>
              <span class="ca-badge" :class="String(row.alert_level || 'low')">{{ levelText(String(row.alert_level || 'low')) }}</span>
            </div>
          </div>
        </article>

        <article class="ca-card ca-card-fixed">
          <div class="ca-card-head">
            <h4>合同条款金额无法匹配预警</h4>
            <span class="ca-chip warn">{{ amountMismatchRows.length }} 条</span>
          </div>
          <div class="ca-list ca-list-scroll" v-if="!loadingMatches">
            <div v-if="!amountMismatchRows.length" class="ca-empty">暂无金额无法匹配合同款项</div>
            <div v-for="row in amountMismatchRows" :key="`mis_${row.bill?.bill_id}`" class="ca-row">
              <div class="ca-row-main">
                <div class="ca-row-title">{{ esc(row.bill?.contract_title || `合同-${row.bill?.contract_id || 0}`) }}</div>
                <div class="ca-row-sub">
                  条款 #{{ Number(row.bill?.bill_id || 0) }} · {{ fmtMoney(Number(row.bill?.amount || 0)) }} · {{ esc(row.bill?.remark || '-') }}
                </div>
              </div>
              <span class="ca-badge high">预警</span>
            </div>
          </div>
        </article>
      </div>
    </section>

    <article class="ca-card ca-card-wide ca-card-standalone">
      <div class="ca-card-head">
        <h4>合同条款与短信确认匹配功能卡片</h4>
        <button type="button" class="ca-btn primary" :disabled="!selectedBillId || !selectedSmsId || confirming || demoMatching" @click="confirmMatch">
          {{ demoMatching ? '虚拟样例' : (confirming ? '确认中...' : '确认匹配') }}
        </button>
      </div>

      <div class="ca-match">
        <div class="ca-col">
          <div class="ca-col-box">
            <div class="ca-col-title">未匹配合同款项</div>
            <div class="ca-list compact">
              <div v-if="!matchRows.length" class="ca-empty">暂无待匹配合同款项</div>
              <button
                v-for="row in matchRows"
                :key="`bill_${row.bill?.bill_id}`"
                type="button"
                class="ca-select-row"
                :class="{ active: Number(row.bill?.bill_id || 0) === selectedBillId }"
                @click="chooseBill(Number(row.bill?.bill_id || 0))"
              >
                <div class="ca-row-title">{{ esc(row.bill?.contract_title || `合同-${row.bill?.contract_id || 0}`) }}</div>
                <div class="ca-row-sub">条款 #{{ Number(row.bill?.bill_id || 0) }} · {{ fmtMoney(Number(row.bill?.amount || 0)) }} · 候选短信 {{ Number(row.candidate_count || 0) }}</div>
                <div class="ca-row-sub ca-remark-row" :data-full-text="esc(row.bill?.remark || '-')" :title="esc(row.bill?.remark || '-')">
                  <span class="ca-remark-text">{{ esc(row.bill?.remark || '-') }}</span>
                </div>
              </button>
            </div>
          </div>
        </div>

        <div class="ca-col">
          <div class="ca-col-box">
            <div class="ca-col-title">候选短信</div>
            <div class="ca-list compact">
              <div v-if="!selectedCandidates.length" class="ca-empty">当前合同款项暂无候选短信</div>
              <button
                v-for="item in selectedCandidates"
                :key="`sms_${item.id}`"
                type="button"
                class="ca-select-row ca-sms-row"
                :class="{ active: Number(item.id || 0) === selectedSmsId }"
                @click="chooseSms(Number(item.id || 0))"
              >
                <div class="ca-row-title">短信 #{{ Number(item.id || 0) }} · {{ item.direction === 'in' ? '收入' : '支出' }}</div>
                <div class="ca-row-sub">{{ esc(item.tx_date || '-') }} · {{ fmtMoney(Number(item.amount || 0)) }} · 尾号 {{ esc(item.account_tail || '-') }}</div>
                <div class="ca-row-sub">{{ esc(item.description || '-') }}</div>
              </button>
            </div>
          </div>
        </div>
      </div>
    </article>

    <article class="ca-card ca-card-wide ca-card-standalone">
      <div class="ca-card-head">
        <h4>合同条款关联展示</h4>
        <span class="ca-chip">共 {{ contractsTotal }} 份合同</span>
      </div>

      <div class="ca-split-toolbar">
        <input
          v-model.trim="contractKeyword"
          class="ca-input"
          type="text"
          placeholder="搜索合同名 / 项目 / 甲乙方"
          @keydown.enter="runContractSearch"
        />
        <button type="button" class="ca-btn" @click="runContractSearch" :disabled="contractsLoading">查询</button>
      </div>

      <div class="ca-contract-split">
        <section class="split-left">
          <div v-if="contractsLoading" class="ca-empty">合同加载中...</div>
          <div v-else-if="!contractRows.length" class="ca-empty">暂无合同数据</div>
          <button
            v-for="c in contractRows"
            :key="`c_${c.id}`"
            type="button"
            class="ca-contract-item"
            :class="{ active: Number(c.id || 0) === selectedContractId }"
            @click="chooseContract(Number(c.id || 0))"
          >
            <div class="ca-row-title">{{ esc(c.title || `合同-${c.id}`) }}</div>
            <div class="ca-row-sub">{{ esc(c.project_name || '-') }} · 条款 {{ Number(c.item_count || 0) }}</div>
            <div class="ca-row-sub">应付 {{ fmtMoney(Number(c.payable_total || 0)) }} / 应收 {{ fmtMoney(Number(c.receivable_total || 0)) }}</div>
          </button>
        </section>

        <section class="split-right">
          <header class="split-detail-head">
            <div class="ca-row-title">{{ esc(String(contractDetail?.title || activeContract?.title || '请选择左侧合同')) }}</div>
            <div class="ca-row-sub">{{ contractMeta || '选择合同后显示条款详情' }}</div>
          </header>

          <div v-if="contractDetailLoading" class="ca-empty">条款详情加载中...</div>
          <div v-else-if="!contractItems.length" class="ca-empty">当前合同暂无条款</div>
          <div v-else class="split-items-wrap">
            <table class="split-table">
              <thead>
                <tr>
                  <th>条款说明</th>
                  <th>类型</th>
                  <th>金额</th>
                  <th>交付状态</th>
                </tr>
              </thead>
              <tbody>
                <tr
                  v-for="item in contractItems"
                  :key="`bi_${item.id}`"
                  :data-ca-bill-id="Number(item.id || 0)"
                  :class="{ focused: isFocusedBill(Number(item.id || 0)) }"
                >
                  <td>{{ esc(item.remark || item.description || '-') }}</td>
                  <td>{{ billTypeText(String(item.bill_type || '')) }}</td>
                  <td>{{ fmtMoney(Number(item.amount || 0)) }}</td>
                  <td>
                    <span class="ca-badge" :class="Number(item.is_finished || 0) === 1 ? 'low' : 'medium'">
                      {{ billStatusText(Number(item.is_finished || 0)) }}
                    </span>
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
        </section>
      </div>
    </article>

    <div class="ca-status" :class="statusKind" v-if="statusText">{{ statusText }}</div>
  </section>
</template>

<style scoped>
.ca-panel-root {
  margin-top: 12px;
  display: grid;
  gap: 10px;
}

.ca-panel {
  margin-top: 0;
  border: 1px solid #c9cdd4;
  background: #ffffff;
  border-radius: 4px;
  padding: 12px;
}

.ca-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
}

.ca-head h3 {
  margin-top: 4px;
  font-size: 1.08rem;
  color: #1d2129;
}

.ca-actions {
  display: inline-flex;
  align-items: center;
  gap: 8px;
}

.ca-inline {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  color: #1d2129;
  font-size: 0.76rem;
}

.ca-input {
  width: 86px;
  height: 30px;
  border: 1px solid #c9cdd4;
  border-radius: 4px;
  padding: 0 8px;
}

.ca-btn {
  height: 30px;
  border: 1px solid #c9cdd4;
  border-radius: 4px;
  background: #f7f8fa;
  color: #1d2129;
  font-size: 0.76rem;
  padding: 0 10px;
  cursor: pointer;
}

.ca-btn.primary {
  border-color: #165dff;
  background: #165dff;
  color: #fff;
}

.ca-btn:disabled {
  cursor: not-allowed;
  opacity: 0.6;
}

.ca-kpis {
  margin-top: 10px;
  display: grid;
  gap: 8px;
  grid-template-columns: repeat(4, minmax(0, 1fr));
}

.ca-kpi {
  border: 1px solid #c9cdd4;
  border-radius: 4px;
  background: #f7f8fa;
  padding: 8px 10px;
}

.ca-kpi span {
  color: #4e5969;
  font-size: 0.72rem;
}

.ca-kpi strong {
  display: block;
  margin-top: 4px;
  color: #165dff;
  font-size: 0.98rem;
}

.ca-grid {
  margin-top: 10px;
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
}

.ca-card {
  border: 1px solid #c9cdd4;
  border-radius: 4px;
  background: #fff;
  padding: 10px;
  min-height: 220px;
}

.ca-card-standalone {
  margin: 0;
}

.ca-card-fixed {
  height: 420px;
  display: flex;
  flex-direction: column;
}

.ca-card-wide {
  grid-column: 1 / -1;
  min-height: 0;
  height: 520px;
  display: flex;
  flex-direction: column;
  overflow-x: hidden;
}

.ca-card-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
  margin-bottom: 8px;
}

.ca-card-head h4 {
  margin: 0;
  font-size: 0.9rem;
  color: #1d2129;
}

.ca-chip {
  border: 1px solid #c9cdd4;
  background: #f7f8fa;
  color: #1d2129;
  border-radius: 999px;
  font-size: 0.7rem;
  padding: 2px 7px;
}

.ca-chip.warn {
  border-color: #d8ac66;
  color: #99671f;
  background: #f7f8fa;
}

.ca-list {
  display: grid;
  gap: 6px;
}

.ca-list-scroll {
  flex: 1;
  min-height: 0;
  overflow: auto;
  padding-right: 2px;
}

.ca-list.compact {
  display: flex;
  flex-direction: column;
  align-items: stretch;
  flex: 1;
  min-height: 0;
  max-height: none;
  overflow-y: auto;
  overflow-x: hidden;
  padding: 0 8px;
  box-sizing: border-box;
  scrollbar-gutter: stable both-edges;
}

.ca-row,
.ca-select-row {
  border: 1px solid #e5e6eb;
  border-radius: 4px;
  background: #ffffff;
  padding: 7px 8px;
}

.ca-select-row {
  display: block;
  text-align: left;
  cursor: pointer;
  width: 100%;
  max-width: 100%;
  min-width: 0;
  box-sizing: border-box;
  margin: 0;
}

.ca-select-row:focus,
.ca-select-row:focus-visible {
  outline: none;
  box-shadow: inset 0 0 0 2px #165dff;
}

.ca-sms-row {
  min-height: 88px;
  max-height: 88px;
  overflow: hidden;
}

.ca-list.compact > * {
  max-width: 100%;
  min-width: 0;
}

.ca-select-row.active {
  border-color: #165dff;
  background: #e8f3ff;
}

.ca-row-main {
  min-width: 0;
}

.ca-row-title {
  font-size: 0.8rem;
  color: #1d2129;
  font-weight: 700;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.ca-row-sub {
  margin-top: 3px;
  font-size: 0.72rem;
  color: #4e5969;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.ca-remark-row {
  position: relative;
  overflow: visible;
  text-overflow: clip;
  white-space: normal;
}

.ca-remark-text {
  display: inline-block;
  max-width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  vertical-align: bottom;
}

.ca-select-row:hover .ca-remark-row::after {
  content: attr(data-full-text);
  position: absolute;
  left: 0;
  top: calc(100% + 6px);
  z-index: 5;
  max-width: min(420px, 90vw);
  padding: 8px 10px;
  border-radius: 6px;
  border: 1px solid #c9cdd4;
  background: #f7f8fa;
  color: #1d2129;
  box-shadow: 0 8px 20px rgba(78, 56, 36, 0.14);
  line-height: 1.45;
  font-size: 0.72rem;
  white-space: normal;
  word-break: break-word;
  pointer-events: none;
}

.ca-badge {
  border-radius: 999px;
  font-size: 0.68rem;
  padding: 2px 7px;
  border: 1px solid transparent;
}

.ca-badge.high {
  color: #165dff;
  border-color: #bedaff;
  background: #e8f3ff;
}

.ca-badge.medium {
  color: #9a671f;
  border-color: #e3c598;
  background: #f7f8fa;
}

.ca-badge.low {
  color: #1d2129;
  border-color: #c9cdd4;
  background: #f7f8fa;
}

.ca-empty {
  width: 100%;
  box-sizing: border-box;
  color: #4e5969;
  font-size: 0.76rem;
  text-align: center;
  border: 1px dashed #c9cdd4;
  border-radius: 4px;
  padding: 16px 8px;
}

.ca-match {
  flex: 1;
  min-height: 0;
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 10px;
  overflow-x: hidden;
}

.ca-col {
  display: flex;
  flex-direction: column;
  min-width: 0;
  min-height: 0;
}

.ca-col-box {
  flex: 1;
  min-height: 0;
  border: 1px solid #e5e6eb;
  border-radius: 4px;
  background: #ffffff;
  padding: 8px;
  display: flex;
  flex-direction: column;
  overflow-x: hidden;
}

.ca-col-title {
  margin-bottom: 6px;
  color: #1d2129;
  font-size: 0.76rem;
}

.ca-split-toolbar {
  display: flex;
  gap: 8px;
  margin-bottom: 8px;
}

.ca-split-toolbar .ca-input {
  width: 280px;
  max-width: 100%;
}

.ca-contract-split {
  flex: 1;
  display: grid;
  grid-template-columns: 40% 60%;
  gap: 10px;
  min-height: 0;
}

.split-left,
.split-right {
  border: 1px solid #e5e6eb;
  border-radius: 4px;
  background: #ffffff;
  min-height: 0;
}

.split-left {
  overflow: auto;
  padding: 8px;
  display: grid;
  gap: 6px;
}

.ca-contract-item {
  border: 1px solid #e5e6eb;
  border-radius: 4px;
  background: #fff;
  padding: 8px;
  text-align: left;
  cursor: pointer;
}

.ca-contract-item.active {
  border-color: #165dff;
  background: #e8f3ff;
}

.split-right {
  display: flex;
  flex-direction: column;
  overflow: hidden;
}

.split-detail-head {
  padding: 10px;
  border-bottom: 1px solid #e5e6eb;
}

.split-items-wrap {
  flex: 1;
  min-height: 0;
  overflow: auto;
}

.split-table {
  width: 100%;
  border-collapse: collapse;
  font-size: 0.76rem;
}

.split-table th,
.split-table td {
  border-bottom: 1px solid #e5e6eb;
  text-align: left;
  padding: 7px 8px;
  vertical-align: top;
}

.split-table th {
  position: sticky;
  top: 0;
  z-index: 1;
  background: #f7f8fa;
  color: #4e5969;
}

.split-table tbody tr.focused {
  background: rgba(248, 196, 102, 0.24);
}

.ca-status {
  margin-top: 10px;
  font-size: 0.76rem;
  color: #1d2129;
}

.ca-status.ok {
  color: #2f7a4e;
}

.ca-status.err {
  color: #165dff;
}

@media (max-width: 1200px) {
  .ca-card-wide {
    height: 460px;
  }

  .ca-kpis,
  .ca-grid,
  .ca-match {
    grid-template-columns: 1fr;
  }

  .ca-contract-split {
    grid-template-columns: 1fr;
    min-height: 0;
  }

  .ca-card-wide {
    grid-column: auto;
  }
}
</style>
