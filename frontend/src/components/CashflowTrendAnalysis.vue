r<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import * as echarts from 'echarts';

type TrendPeriod = 'day' | 'week' | 'month' | 'quarter' | 'year';

type TrendOptionPayload = {
  option: Record<string, any>;
};

type BankFlowRow = {
  bank_name: string;
  inflow: number;
  outflow: number;
  net: number;
  account_count: number;
};

type LedgerRow = {
  id: number;
  tx_date: string;
  bank_name: string;
  account_tail: string;
  direction: 'in' | 'out' | string;
  amount: number;
  balance: number;
  description: string;
  source: string;
  company_short: string;
  contract_found?: number;
  contract_id?: number;
  contract_title?: string;
  bill_id?: number;
  bill_amount?: number;
  bill_remark?: string;
};

type ContractDetailModalState = {
  visible: boolean;
  contractId: number;
  billId: number;
  contractTitle: string;
  billAmount: number;
  billRemark: string;
  smsInfo: string;
};

type SummaryModalState = {
  visible: boolean;
  text: string;
};

type CompanyItem = {
  id: string;
  name: string;
  short?: string;
  color?: string;
};

const periods: Array<{ value: TrendPeriod; label: string }> = [
  { value: 'day', label: '日' },
  { value: 'week', label: '周' },
  { value: 'month', label: '月' },
  { value: 'quarter', label: '季' },
  { value: 'year', label: '年' }
];

const chartRef = ref<HTMLDivElement | null>(null);
let chart: echarts.ECharts | null = null;
let resizeObserver: ResizeObserver | null = null;
const route = useRoute();
const router = useRouter();

const loading = ref(false);
const loadError = ref('');
const period = ref<TrendPeriod>('month');
const companyList = ref<CompanyItem[]>([]);
const scopeType = ref<'company' | ''>('');
const scopeId = ref('');
const routeReady = ref(false);

const filters = ref({
  dateFrom: '',
  dateTo: '',
  direction: '',
  bankName: '',
  accountTail: ''
});

const trendOption = ref<Record<string, any> | null>(null);
const bankFlowRows = ref<BankFlowRow[]>([]);
const ledgerRows = ref<LedgerRow[]>([]);
const summaryMetricsData = ref({
  inflow: 0,
  outflow: 0,
  balance: 0,
});
const total = ref(0);
const pageSize = 30;
const offset = ref(0);
const modalState = ref<ContractDetailModalState>({
  visible: false,
  contractId: 0,
  billId: 0,
  contractTitle: '',
  billAmount: 0,
  billRemark: '',
  smsInfo: ''
});
const summaryModal = ref<SummaryModalState>({
  visible: false,
  text: ''
});

const pageText = computed(() => {
  if (!total.value) return '共 0 条';
  const start = offset.value + 1;
  const end = Math.min(offset.value + pageSize, total.value);
  return `${start}-${end} / 共 ${total.value} 条`;
});

const canPrev = computed(() => offset.value > 0);
const canNext = computed(() => offset.value + pageSize < total.value);

const formatAmount = (v: number): string => {
  const n = Number(v || 0);
  const abs = Math.abs(n);
  if (abs >= 1e8) return `${(n / 1e8).toFixed(2)}亿`;
  if (abs >= 1e4) return `${(n / 1e4).toFixed(2)}万`;
  return n.toFixed(2);
};

const formatDate = (iso: string): string => {
  const v = String(iso || '');
  return v.length >= 10 ? v.slice(0, 10) : v;
};

const formatCurrency = (v: number): string => {
  const n = Number(v || 0);
  return `¥${n.toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`;
};

const formatNumberAmount = (v: number): string => {
  const n = Number(v || 0);
  return n.toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
};

const summaryMetrics = computed(() => {
  return {
    inflow: Number(summaryMetricsData.value.inflow || 0),
    outflow: Number(summaryMetricsData.value.outflow || 0),
    balance: Number(summaryMetricsData.value.balance || 0),
  };
});

const directionText = (direction: string): string => {
  if (direction === 'in') return '收入';
  if (direction === 'out') return '支出';
  return '未知';
};

const closeContractModal = (): void => {
  modalState.value.visible = false;
};

const isSummaryOverflow = (text: string): boolean => {
  return String(text || '').trim().length > 22;
};

const openSummaryModal = (text: string): void => {
  const clean = String(text || '').trim();
  if (!isSummaryOverflow(clean)) return;
  summaryModal.value = { visible: true, text: clean };
};

const closeSummaryModal = (): void => {
  summaryModal.value.visible = false;
};

const formatXAxisLabelByPeriod = (raw: unknown): string => {
  const text = String(raw ?? '').trim();
  if (!text) return '';
  const byMonth = period.value === 'quarter' || period.value === 'year';

  if (!byMonth) {
    if (/^\d{4}-\d{2}-\d{2}$/.test(text)) return `${Number(text.slice(8, 10))}日`;
    if (/^\d{2}-\d{2}$/.test(text)) return `${Number(text.slice(3, 5))}日`;
    if (/^\d{1,2}$/.test(text)) return `${Number(text)}日`;
    const dayMatch = text.match(/(\d{1,2})\s*日?/);
    if (dayMatch) return `${Number(dayMatch[1])}日`;
    return text;
  }

  if (/^\d{4}-\d{2}(?:-\d{2})?$/.test(text)) return `${Number(text.slice(5, 7))}月`;
  if (/^\d{1,2}$/.test(text)) return `${Number(text)}月`;
  const monthMatch = text.match(/(\d{1,2})\s*月?/);
  if (monthMatch) return `${Number(monthMatch[1])}月`;
  return text;
};

const openContractModal = (row: LedgerRow): void => {
  if (Number(row.contract_found || 0) !== 1) return;
  const smsInfo = [
    formatDate(row.tx_date),
    directionText(row.direction),
    formatCurrency(Number(row.amount || 0)),
    String(row.description || '-')
  ].join(' · ');

  modalState.value = {
    visible: true,
    contractId: Number(row.contract_id || 0),
    billId: Number(row.bill_id || 0),
    contractTitle: String(row.contract_title || '未命名合同'),
    billAmount: Number(row.bill_amount || 0),
    billRemark: String(row.bill_remark || '-'),
    smsInfo,
  };
};

const jumpToContractMonitor = (): void => {
  const contractId = Number(modalState.value.contractId || 0);
  const billId = Number(modalState.value.billId || 0);
  if (!contractId || !billId) return;
  closeContractModal();
  router.push({
    path: '/monitoring-trace',
    query: {
      s: '合同关联监测',
      t: '合同关联监测',
      contract_id: String(contractId),
      bill_id: String(billId),
      from: 'trend'
    }
  });
};

const applyTrendOption = async (): Promise<void> => {
  if (!chartRef.value || !trendOption.value) return;
  if (chart && chart.getDom() !== chartRef.value) {
    chart.dispose();
    chart = null;
  }
  if (!chart) chart = echarts.init(chartRef.value);

  const option = JSON.parse(JSON.stringify(trendOption.value));
  option.backgroundColor = '#ffffff';
  option.color = ['#165dff', '#ef4444', '#10b981', '#f59e0b', '#165dff'];

  const paletteByName = (name: string) => {
    const n = String(name || '');
    if (n.includes('流入') || n.toLowerCase().includes('inflow')) {
      return { line: '#365bbe', area: 'rgba(54,91,190,.05)', item: '#365bbe' };
    }
    if (n.includes('流出') || n.toLowerCase().includes('outflow')) {
      return { line: '#8392ab', area: 'rgba(131,146,171,.04)', item: '#8392ab' };
    }
    if (n.includes('净') || n.toLowerCase().includes('net')) {
      return { line: '#23796d', area: 'rgba(35,121,109,.04)', item: '#23796d' };
    }
    return { line: '#f59e0b', area: 'rgba(245,158,11,0.14)', item: '#fbbf24' };
  };
  option.grid = {
    left: 56,
    right: 24,
    top: 56,
    bottom: 38,
    containLabel: true,
    ...(option.grid || {})
  };

  option.legend = {
    top: 8,
    left: 10,
    textStyle: { color: '#4e5969', fontSize: 12 },
    ...(option.legend || {})
  };

  if (Array.isArray(option.xAxis)) {
    option.xAxis = option.xAxis.map((axis: Record<string, any>) => ({
      axisLabel: {
        color: '#86909c',
        fontSize: 11,
        hideOverlap: true,
        ...(axis?.axisLabel || {}),
        formatter: (v: unknown) => formatXAxisLabelByPeriod(v),
      },
      axisLine: { lineStyle: { color: '#c9cdd4' }, ...(axis?.axisLine || {}) },
      splitLine: { show: false, ...(axis?.splitLine || {}) },
      ...(axis || {})
    }));
  } else if (option.xAxis) {
    option.xAxis = {
      axisLabel: {
        color: '#86909c',
        fontSize: 11,
        hideOverlap: true,
        ...(option.xAxis.axisLabel || {}),
        formatter: (v: unknown) => formatXAxisLabelByPeriod(v),
      },
      axisLine: { lineStyle: { color: '#c9cdd4' }, ...(option.xAxis.axisLine || {}) },
      splitLine: { show: false, ...(option.xAxis.splitLine || {}) },
      ...option.xAxis
    };
  }

  if (Array.isArray(option.yAxis)) {
    option.yAxis = option.yAxis.map((axis: Record<string, any>) => ({
      axisLabel: { color: '#86909c', fontSize: 11, ...(axis?.axisLabel || {}) },
      axisLine: { show: false, ...(axis?.axisLine || {}) },
      splitLine: { lineStyle: { color: '#e5e6eb' }, ...(axis?.splitLine || {}) },
      ...(axis || {})
    }));
  } else if (option.yAxis) {
    option.yAxis = {
      axisLabel: { color: '#86909c', fontSize: 11, ...(option.yAxis.axisLabel || {}) },
      axisLine: { show: false, ...(option.yAxis.axisLine || {}) },
      splitLine: { lineStyle: { color: '#e5e6eb' }, ...(option.yAxis.splitLine || {}) },
      ...option.yAxis
    };
  }

  if (Array.isArray(option.series)) {
    option.series = option.series.map((s: Record<string, any>) => {
      const picked = paletteByName(String(s?.name || ''));
      const mapped: Record<string, any> = {
        ...s,
        lineStyle: { width: 2.5, color: picked.line, ...(s?.lineStyle || {}) },
        itemStyle: { color: picked.item, borderColor: '#ffffff', borderWidth: 1, ...(s?.itemStyle || {}) }
      };

      if (s?.type === 'line') {
        mapped.smooth = s?.smooth ?? 0.26;
        mapped.areaStyle = { color: picked.area, ...(s?.areaStyle || {}) };
      }

      if (s?.type === 'bar') {
        mapped.barMaxWidth = s?.barMaxWidth ?? 18;
        mapped.itemStyle = {
          color: picked.item,
          borderRadius: [5, 5, 0, 0],
          ...(s?.itemStyle || {})
        };
      }

      if (s?.label?.formatter === '{_fmt}') {
        mapped.label = {
          ...s.label,
          color: '#4e5969',
          formatter: (p: any) => formatAmount(Number(p?.value || 0))
        };
      }
      return mapped;
    });
  }

  option.tooltip = {
    trigger: 'axis',
    backgroundColor: 'rgba(255,255,255,0.96)',
    borderColor: '#c9cdd4',
    borderWidth: 1,
    textStyle: { color: '#1d2129' },
    ...(option.tooltip || {})
  };

  chart.setOption(option, true);
  chart.resize();
};

const buildQuery = (
  extra: Record<string, string | number | undefined> = {},
  options: { includeDirection?: boolean } = {}
): string => {
  const q = new URLSearchParams();
  const bankName = String(filters.value.bankName || '').trim();
  const accountTail = String(filters.value.accountTail || '').trim();
  const includeDirection = options.includeDirection !== false;
  q.set('period', period.value);
  if (scopeType.value) q.set('scope_type', scopeType.value);
  if (scopeId.value) q.set('scope_id', scopeId.value);
  if (filters.value.dateFrom) q.set('date_from', filters.value.dateFrom);
  if (filters.value.dateTo) q.set('date_to', filters.value.dateTo);
  if (includeDirection && filters.value.direction) q.set('direction', filters.value.direction);
  if (bankName) q.set('bank_name', bankName);
  if (accountTail) q.set('account_tail', accountTail);

  Object.entries(extra).forEach(([k, v]) => {
    if (v === undefined || v === null || `${v}` === '') return;
    q.set(k, String(v));
  });
  return q.toString();
};

const fetchCompanies = async (): Promise<void> => {
  const base = import.meta.env.VITE_API_BASE ?? '';
  const resp = await fetch(`${base}/api/v1/galaxy/companies`, { credentials: 'include' });
  if (!resp.ok) return;
  const payload = await resp.json();
  if (payload?.code !== 0) return;
  const rows = Array.isArray(payload?.data?.companies) ? payload.data.companies : [];
  companyList.value = rows
    .map((r: any) => ({
      id: String(r?.id || ''),
      name: String(r?.name || ''),
      short: String(r?.short || ''),
      color: String(r?.color || '')
    }))
    .filter((r: CompanyItem) => r.id);
};

const applyQueryScope = (): void => {
  const inTrendPage = typeof route.query.t === 'string' && route.query.t.includes('现金变化趋势分析');
  if (!inTrendPage) return;

  const qScopeType = typeof route.query.scope_type === 'string' ? route.query.scope_type : '';
  const qScopeId = typeof route.query.scope_id === 'string' ? route.query.scope_id : '';
  if (qScopeType === 'company' && qScopeId) {
    scopeType.value = 'company';
    scopeId.value = qScopeId;
  } else {
    scopeType.value = '';
    scopeId.value = '';
  }

  const qBank = typeof route.query.bank_name === 'string' ? route.query.bank_name : '';
  const qTail = typeof route.query.account_tail === 'string' ? route.query.account_tail : '';
  const qDirection = typeof route.query.direction === 'string' ? route.query.direction : '';
  const qDateFrom = typeof route.query.date_from === 'string' ? route.query.date_from : '';
  const qDateTo = typeof route.query.date_to === 'string' ? route.query.date_to : '';

  // 路由未传筛选时，显式重置为“全部银行/全部账户”。
  filters.value.bankName = qBank ? qBank.trim() : '';
  filters.value.accountTail = qTail ? qTail.trim() : '';
  if (qDirection === 'in' || qDirection === 'out') filters.value.direction = qDirection;
  if (qDateFrom) filters.value.dateFrom = qDateFrom;
  if (qDateTo) filters.value.dateTo = qDateTo;
};

const fetchTrend = async (): Promise<void> => {
  const base = import.meta.env.VITE_API_BASE ?? '';
  const resp = await fetch(`${base}/api/v1/galaxy/trend?${buildQuery()}`, { credentials: 'include' });
  if (!resp.ok) throw new Error(`trend HTTP ${resp.status}`);
  const payload = await resp.json();
  if (payload?.code !== 0 || !payload?.data?.option) throw new Error('趋势图数据格式不正确');
  trendOption.value = (payload.data as TrendOptionPayload).option;
};

const fetchBankFlow = async (): Promise<void> => {
  const base = import.meta.env.VITE_API_BASE ?? '';
  const resp = await fetch(`${base}/api/v1/galaxy/bank-flow?${buildQuery({ limit: 20 })}`, { credentials: 'include' });
  if (!resp.ok) throw new Error(`bank-flow HTTP ${resp.status}`);
  const payload = await resp.json();
  if (payload?.code !== 0) throw new Error('银行收支数据格式不正确');
  bankFlowRows.value = Array.isArray(payload?.data?.rows) ? payload.data.rows : [];
};

const fetchLedger = async (): Promise<void> => {
  const base = import.meta.env.VITE_API_BASE ?? '';
  const resp = await fetch(`${base}/api/v1/galaxy/records?${buildQuery({ limit: pageSize, offset: offset.value })}`, { credentials: 'include' });
  if (!resp.ok) throw new Error(`records HTTP ${resp.status}`);
  const payload = await resp.json();
  if (payload?.code !== 0 || !Array.isArray(payload?.data)) throw new Error('收支明细数据格式不正确');
  total.value = Number(payload?.total || 0);
  ledgerRows.value = payload.data as LedgerRow[];
};

const fetchSummaryMetrics = async (): Promise<void> => {
  const base = import.meta.env.VITE_API_BASE ?? '';
  const query = buildQuery({}, { includeDirection: false });
  const resp = await fetch(`${base}/api/v1/galaxy/summary?${query}`, { credentials: 'include' });
  if (!resp.ok) throw new Error(`summary HTTP ${resp.status}`);
  const payload = await resp.json();
  if (payload?.code !== 0 || !payload?.data) throw new Error('汇总数据格式不正确');
  summaryMetricsData.value = {
    inflow: Number(payload?.data?.inflow || 0),
    outflow: Number(payload?.data?.outflow || 0),
    balance: Number(payload?.data?.balance || 0),
  };
};

const reloadAll = async (): Promise<void> => {
  loading.value = true;
  loadError.value = '';
  try {
    await Promise.all([fetchTrend(), fetchBankFlow(), fetchLedger(), fetchSummaryMetrics()]);
    await nextTick();
    await applyTrendOption();
  } catch {
    loadError.value = '趋势分析数据加载失败，请检查后端服务、接口与数据库连接。';
    trendOption.value = null;
    bankFlowRows.value = [];
    ledgerRows.value = [];
    summaryMetricsData.value = { inflow: 0, outflow: 0, balance: 0 };
    total.value = 0;
  } finally {
    loading.value = false;
  }
};

const applyFilters = (): void => {
  filters.value.bankName = String(filters.value.bankName || '').trim();
  filters.value.accountTail = String(filters.value.accountTail || '').trim();
  offset.value = 0;
  reloadAll();
};

const chooseAllCompanies = (): void => {
  scopeType.value = '';
  scopeId.value = '';
  applyFilters();
};

const chooseCompany = (companyId: string): void => {
  const cid = String(companyId || '');
  if (!cid) return;
  scopeType.value = 'company';
  scopeId.value = cid;
  applyFilters();
};

const prevPage = (): void => {
  if (!canPrev.value) return;
  offset.value = Math.max(0, offset.value - pageSize);
  reloadAll();
};

const nextPage = (): void => {
  if (!canNext.value) return;
  offset.value += pageSize;
  reloadAll();
};

const quickFillDate = (p: TrendPeriod): void => {
  const now = new Date();
  const fmt = (d: Date) => {
    const y = d.getFullYear();
    const m = String(d.getMonth() + 1).padStart(2, '0');
    const day = String(d.getDate()).padStart(2, '0');
    return `${y}-${m}-${day}`;
  };

  if (p === 'day') {
    const t = fmt(now);
    filters.value.dateFrom = t;
    filters.value.dateTo = t;
    return;
  }

  if (p === 'week') {
    const start = new Date(now);
    const day = start.getDay();
    const diffToMon = day === 0 ? -6 : 1 - day;
    start.setDate(start.getDate() + diffToMon);
    const end = new Date(start);
    end.setDate(start.getDate() + 6);
    filters.value.dateFrom = fmt(start);
    filters.value.dateTo = fmt(end);
    return;
  }

  if (p === 'month') {
    const start = new Date(now.getFullYear(), now.getMonth(), 1);
    const end = new Date(now.getFullYear(), now.getMonth() + 1, 0);
    filters.value.dateFrom = fmt(start);
    filters.value.dateTo = fmt(end);
    return;
  }

  if (p === 'quarter') {
    const qStartMonth = Math.floor(now.getMonth() / 3) * 3;
    const start = new Date(now.getFullYear(), qStartMonth, 1);
    const end = new Date(now.getFullYear(), qStartMonth + 3, 0);
    filters.value.dateFrom = fmt(start);
    filters.value.dateTo = fmt(end);
    return;
  }

  filters.value.dateFrom = `${now.getFullYear()}-01-01`;
  filters.value.dateTo = `${now.getFullYear()}-12-31`;
};

watch(period, (p) => {
  quickFillDate(p);
  applyFilters();
});

const onResize = () => chart?.resize();

onMounted(async () => {
  await fetchCompanies();
  quickFillDate(period.value);
  applyQueryScope();
  await reloadAll();
  window.addEventListener('resize', onResize);
  if (chartRef.value) {
    resizeObserver = new ResizeObserver(() => {
      chart?.resize();
    });
    resizeObserver.observe(chartRef.value);
  }
  routeReady.value = true;
});

watch(
  () => [route.query.t, route.query.scope_type, route.query.scope_id, route.query.bank_name, route.query.account_tail, route.query.direction, route.query.date_from, route.query.date_to],
  () => {
    if (!routeReady.value) return;
    applyQueryScope();
    applyFilters();
  }
);

onBeforeUnmount(() => {
  window.removeEventListener('resize', onResize);
  resizeObserver?.disconnect();
  resizeObserver = null;
  chart?.dispose();
  chart = null;
  document.body.classList.remove('modal-open');
});

watch(
  () => modalState.value.visible || summaryModal.value.visible,
  (visible) => {
    document.body.classList.toggle('modal-open', visible);
  }
);
</script>

<template>
  <section class="trend-analysis">
    <header class="trend-overview-card">
      <div class="overview-title-row">
        <div><h5>资金概览</h5><p>区间内累计收支 · 余额截至所选结束日期 · 单位：元</p></div>
        <div class="period-tabs" role="group" aria-label="选择时间周期">
          <button v-for="p in periods" :key="p.value" type="button" class="tab-btn" :aria-pressed="period === p.value" :class="{ active: period === p.value }" @click="period = p.value">{{ p.label }}</button>
        </div>
      </div>
      <div class="overview-metrics-row">
        <div class="metric-card metric-inflow">
          <div class="metric-label">流入合计</div>
          <div class="metric-value">{{ formatNumberAmount(summaryMetrics.inflow) }}</div>
        </div>
        <div class="metric-card metric-outflow">
          <div class="metric-label">流出合计</div>
          <div class="metric-value">{{ formatNumberAmount(summaryMetrics.outflow) }}</div>
        </div>
        <div class="metric-card metric-balance">
          <div class="metric-label">账户余额</div>
          <div class="metric-value">{{ formatNumberAmount(summaryMetrics.balance) }}</div>
        </div>
      </div>
    </header>

    <div v-if="loading" class="state-box">正在加载趋势分析数据...</div>
    <div v-else-if="loadError" class="state-box error">{{ loadError }}</div>

    <section v-show="!loading && !loadError" class="feature-card trend-main-card">
      <section class="trend-header-card module-sub-card">
        <div class="trend-head">
          <div>
            <h5>现金变化趋势分析</h5>

            <div class="company-inline-nav" aria-label="公司账户导航">
              <button
                type="button"
                class="company-nav-btn"
                :class="{ active: !scopeType || !scopeId }"
                @click="chooseAllCompanies"
              >
                全部公司
              </button>
              <button
                v-for="c in companyList"
                :key="c.id"
                type="button"
                class="company-nav-btn"
                :class="{ active: scopeType === 'company' && scopeId === c.id }"
                @click="chooseCompany(c.id)"
              >
                {{ c.short || c.name || c.id }}
              </button>
            </div>
          </div>
        </div>

        <form class="filters-row" @submit.prevent="applyFilters">
          <label>
            起始日期
            <input v-model="filters.dateFrom" type="date" />
          </label>
          <label>
            截止日期
            <input v-model="filters.dateTo" type="date" />
          </label>
          <label>
            收支方向
            <select v-model="filters.direction">
              <option value="">全部</option>
              <option value="in">流入</option>
              <option value="out">流出</option>
            </select>
          </label>
          <label>
            银行
            <input v-model="filters.bankName" type="text" placeholder="全部银行" />
          </label>
          <label>
            账户尾号
            <input v-model="filters.accountTail" type="text" maxlength="8" placeholder="全部尾号" />
          </label>
          <button type="submit" class="query-btn">查询</button>
        </form>
      </section>

      <section class="module-sub-card bank-flow">
        <div class="section-title">银行账户收支变化</div>
        <div class="bank-table-wrap">
          <table>
            <thead>
              <tr>
                <th>银行</th>
                <th>流入</th>
                <th>流出</th>
                <th>净现金流</th>
                <th>账户数</th>
              </tr>
            </thead>
            <tbody>
              <tr v-if="!bankFlowRows.length">
                <td colspan="5" class="empty">暂无数据</td>
              </tr>
              <tr v-for="row in bankFlowRows" :key="row.bank_name">
                <td>{{ row.bank_name }}</td>
                <td >{{ formatAmount(row.inflow) }}</td>
                <td >{{ formatAmount(row.outflow) }}</td>
                <td :class="row.net < 0 ? 'negative' : 'positive'">{{ formatAmount(row.net) }}</td>
                <td>{{ row.account_count }}</td>
              </tr>
            </tbody>
          </table>
        </div>
      </section>

      <section class="module-sub-card ledger">
        <div class="section-title">收支明细</div>
        <div class="ledger-table-wrap">
          <table>
            <thead>
              <tr>
                <th>日期</th>
                <th>银行 / 账户</th>
                <th>方向</th>
                <th>金额</th>
                <th>余额</th>
                <th>来源</th>
                <th class="summary-col">摘要</th>
                <th>合同详情</th>
              </tr>
            </thead>
            <tbody>
              <tr v-if="!ledgerRows.length">
                <td colspan="8" class="empty">暂无明细</td>
              </tr>
              <tr v-for="row in ledgerRows" :key="row.id">
                <td>{{ formatDate(row.tx_date) }}</td>
                <td>{{ row.bank_name }} / ****{{ row.account_tail }}</td>
                <td :class="row.direction === 'in' ? 'positive' : 'negative'">{{ row.direction === 'in' ? '流入' : '流出' }}</td>
                <td>{{ formatAmount(row.amount) }}</td>
                <td>{{ formatAmount(row.balance) }}</td>
                <td>{{ row.source === 'sms' ? '短信' : row.source || '—' }}</td>
                <td class="summary-col">
                  <span
                    class="summary-text"
                    :class="{ clickable: isSummaryOverflow(row.description || '') }"
                    :title="row.description || '-'"
                    @click="openSummaryModal(row.description || '')"
                  >
                    {{ row.description || '-' }}
                  </span>
                </td>
                <td>
                  <button
                    v-if="Number(row.contract_found || 0) === 1"
                    type="button"
                    class="contract-link-btn"
                    @click="openContractModal(row)"
                  >
                    点击查看
                  </button>
                  <span v-else class="contract-empty">暂未入库</span>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <div class="pager">
          <button type="button" class="pager-btn" :disabled="!canPrev" @click="prevPage">上一页</button>
          <span>{{ pageText }}</span>
          <button type="button" class="pager-btn" :disabled="!canNext" @click="nextPage">下一页</button>
        </div>
      </section>

      <section class="module-sub-card chart-card">
        <div class="section-title">流入 / 流出 / 净现金流趋势对比</div>
        <div class="chart-area">
          <div ref="chartRef" class="trend-chart" />
        </div>
      </section>
    </section>

    <div v-if="modalState.visible" class="contract-modal-mask" @click.self="closeContractModal">
      <article class="contract-modal-card">
        <header class="contract-modal-head">
          <h6>合同款项详情</h6>
          <button type="button" class="contract-modal-close" @click="closeContractModal">关闭</button>
        </header>

        <div class="contract-modal-body">
          <div class="contract-modal-row">
            <span class="label">合同名称</span>
            <span class="value">{{ modalState.contractTitle }}</span>
          </div>
          <div class="contract-modal-row">
            <span class="label">合同款项金额</span>
            <span class="value">{{ formatCurrency(modalState.billAmount) }}</span>
          </div>
          <div class="contract-modal-row">
            <span class="label">款项说明</span>
            <button type="button" class="jump-btn" @click="jumpToContractMonitor">查看该款项交付情况</button>
          </div>
          <div class="contract-modal-row">
            <span class="label">条款备注</span>
            <span class="value">{{ modalState.billRemark || '-' }}</span>
          </div>
          <div class="contract-modal-row">
            <span class="label">短信匹配记录</span>
            <span class="value">{{ modalState.smsInfo }}</span>
          </div>
          <div class="contract-modal-row">
            <span class="label">关联 ID</span>
            <span class="value">合同 {{ modalState.contractId }} / 款项 {{ modalState.billId }}</span>
          </div>
        </div>
      </article>
    </div>

    <div v-if="summaryModal.visible" class="contract-modal-mask" @click.self="closeSummaryModal">
      <article class="summary-modal-card">
        <header class="contract-modal-head">
          <h6>摘要详情</h6>
          <button type="button" class="contract-modal-close" @click="closeSummaryModal">关闭</button>
        </header>
        <div class="summary-modal-body">
          {{ summaryModal.text }}
        </div>
      </article>
    </div>
  </section>
</template>

<style scoped>
.trend-analysis {
  margin-top: 12px;
  display: grid;
  gap: 12px;
  width: 100%;
  min-width: 0;
}

.trend-overview-card { background: var(--cf-surface); border: 1px solid var(--cf-line); padding: 20px 22px; }
.overview-title-row { display:flex; align-items:center; justify-content:space-between; flex-wrap:wrap; gap:12px; }
.overview-title-row h5 { font-size:18px; margin:0; color:var(--cf-ink); font-weight:600; }
.overview-title-row p { margin:5px 0 0; font-size:12px; color:var(--cf-muted); }
.overview-metrics-row { display:grid; grid-template-columns:repeat(auto-fit,minmax(min(100%,175px),1fr)); gap:12px; margin-top:18px; }
.metric-card { min-width:0; background:var(--cf-inset); border-radius:8px; padding:14px 16px; }
.metric-label { color:var(--cf-muted); font-size:13px; }
.metric-value { color:var(--cf-ink); margin-top:7px; font:600 clamp(20px,2vw,30px)/1.2 -apple-system,BlinkMacSystemFont,system-ui,sans-serif; font-variant-numeric:tabular-nums; letter-spacing:-.025em; }
.feature-card {
  border-radius: 4px;
  border: 1px solid #e5e6eb;
  background: #ffffff;
  padding: 12px;
  min-width: 0;
  overflow: hidden;
  box-shadow: none;
}

.trend-header-card {
  padding: 14px;
  background: #ffffff;
}

.trend-main-card {
  padding: 14px;
  display: grid;
  gap: 12px;
}

.module-sub-card {
  border: 1px solid #e5e6eb;
  background: #ffffff;
  border-radius: 4px;
  padding: 12px;
}

.company-nav-wrap {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.company-inline-nav {
  margin-top: 10px;
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.company-nav-btn {
  border: 1px solid #e5e6eb;
  border-radius: 6px;
  padding: 6px 12px;
  background: #ffffff;
  color: #4e5969;
  cursor: pointer;
  font-size: 0.8rem;
}

.company-nav-btn:hover {
  border-color: #165dff;
  background: rgba(22, 93, 255, 0.12);
}

.company-nav-btn.active {
  border-color: #165dff;
  color: #ffffff;
  background: var(--arco-primary);
  font-weight: 600;
}

.trend-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
}

.trend-head h5 {
  margin: 0;
  color: #4e5969;
  font-size: 1rem;
}

.trend-head p {
  margin-top: 4px;
  color: #86909c;
  font-size: 0.82rem;
}

.period-tabs { display:inline-flex; align-items:center; gap:2px; background:var(--cf-inset); padding:3px; border-radius:8px; }
.tab-btn { color:var(--cf-muted); background:transparent; border:1px solid transparent; border-radius:5px; padding:4px 12px; cursor:pointer; }
.tab-btn.active { color:var(--arco-primary); border-color:var(--cf-line); background:var(--cf-surface); font-weight:600; }
.filters-row { display:grid; grid-template-columns:repeat(5,minmax(0,1fr)) auto; align-items:end; gap:10px; margin-top:16px; }
.filters-row label { display:grid; gap:6px; min-width:0; color:var(--cf-muted); font-size:12px; }
.filters-row :is(input,select,.query-btn) { box-sizing:border-box; width:100%; min-width:0; height:36px; margin:0; border:1px solid var(--cf-control); border-radius:6px; padding:0 10px; font:inherit; font-size:13px; }
.filters-row select { appearance:none; padding-right:26px; background:var(--cf-surface) url("data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' width='14' height='14' viewBox='0 0 16 16'%3E%3Cpath d='m4 6 4 4 4-4' fill='none' stroke='%23566175' stroke-width='1.4'/%3E%3C/svg%3E") no-repeat right 8px center; }
.filters-row .query-btn { background:var(--arco-primary); color:white; border-color:transparent; padding-inline:18px; cursor:pointer; }
.filters-row .query-btn:hover { background:var(--arco-primary-hover); }
@media(max-width:1250px) { .filters-row {grid-template-columns:repeat(3,minmax(0,1fr));} }
@media(max-width:660px) { .filters-row {grid-template-columns:repeat(2,minmax(0,1fr));} }
.state-box {
  border-radius: 10px;
  padding: 12px;
  color: #4e5969;
  border: 1px solid #e5e6eb;
  background: #ffffff;
}

.state-box.error {
  color: #92400e;
  border-color: rgba(245, 158, 11, 0.38);
}

.chart-card {
  padding-top: 10px;
  background: #ffffff;
}

.chart-area {
  margin-top: 8px;
  min-width: 0;
}

.trend-chart {
  width: 100%;
  height: 440px;
  border: 1px solid #f2f3f5;
  border-radius: 12px;
  background: #ffffff;
}

.section-title {
  color: #4e5969;
  font-weight: 600;
  font-size: 0.9rem;
  margin-bottom: 8px;
  padding: 2px 2px 8px;
  border-radius: 0;
  background: transparent;
  border: 0;
  border-bottom: 1px solid #f7f8fa;
}

.trend-cards {
  display: grid;
  grid-template-columns: repeat(1, minmax(0, 1fr));
  gap: 12px;
}

.bank-table-wrap,
.ledger-table-wrap {
  overflow: auto;
}

.bank-table-wrap table {
  table-layout: fixed;
}

.bank-table-wrap th,
.bank-table-wrap td {
  width: 20%;
}

.bank-flow {
  max-height: 360px;
  display: flex;
  flex-direction: column;
  min-height: 0;
}

.bank-table-wrap {
  flex: 1;
  min-height: 0;
}

.ledger {
  height: 500px;
  display: flex;
  flex-direction: column;
  min-height: 0;
}

.ledger-table-wrap {
  flex: 1;
  min-height: 0;
}

table {
  width: 100%;
  border-collapse: collapse;
  font-size: 0.8rem;
}

th,
td {
  border-bottom: 1px solid #e5e6eb;
  text-align: left;
  padding: 8px 6px;
  color: #1d2129;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

th.summary-col,
td.summary-col {
  width: 220px;
  min-width: 220px;
  max-width: 220px;
}

.summary-text {
  display: inline-block;
  width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  vertical-align: middle;
}

.summary-text.clickable {
  cursor: pointer;
  color: #0f766e;
}

.summary-text.clickable:hover {
  color: #0b5f58;
}

th {
  color: #86909c;
  font-weight: 600;
  background: #ffffff;
}

.empty {
  text-align: center;
  color: #86909c;
}

.positive {
  color: var(--income);
}

.negative {
  color: var(--expense);
}

.pager {
  margin-top: 10px;
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 8px;
  color: #86909c;
  font-size: 0.8rem;
}

.pager-btn {
  border: 1px solid #c9cdd4;
  border-radius: 8px;
  padding: 4px 8px;
  background: #fff;
  color: #4e5969;
  cursor: pointer;
}

.pager-btn:hover:not(:disabled) {
  border-color: #165dff;
  background: rgba(22, 93, 255, 0.12);
}

.pager-btn:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}

.contract-link-btn {
  border: 1px solid #165dff;
  border-radius: 8px;
  background: rgba(22, 93, 255, 0.1);
  color: #0e42d2;
  font-size: 0.74rem;
  padding: 3px 8px;
  cursor: pointer;
}

.contract-link-btn:hover {
  background: rgba(22, 93, 255, 0.18);
}

.contract-empty {
  color: #86909c;
  font-size: 0.74rem;
}

.contract-modal-mask {
  position: fixed;
  inset: 0;
  background: rgba(15, 23, 42, 0.38);
  display: flex;
  align-items: center;
  justify-content: center;
  z-index: 1800;
  padding: 16px;
}

.contract-modal-card {
  width: min(560px, 100%);
  border: 1px solid #e5e6eb;
  border-radius: 4px;
  background: #ffffff;
  box-shadow: 0 22px 48px rgba(15, 23, 42, 0.18);
  overflow: hidden;
}

.summary-modal-card {
  width: min(620px, 100%);
  border: 1px solid #e5e6eb;
  border-radius: 6px;
  background: #ffffff;
  box-shadow: 0 22px 48px rgba(15, 23, 42, 0.18);
  overflow: hidden;
}

.summary-modal-body {
  padding: 14px;
  color: #1d2129;
  font-size: 0.86rem;
  line-height: 1.7;
  max-height: 56vh;
  overflow: auto;
  white-space: pre-wrap;
  word-break: break-word;
}

.contract-modal-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 12px 14px;
  border-bottom: 1px solid #e5e6eb;
}

.contract-modal-head h6 {
  margin: 0;
  font-size: 0.95rem;
  color: #4e5969;
}

.contract-modal-close {
  border: 1px solid #c9cdd4;
  border-radius: 8px;
  background: #fff;
  color: #4e5969;
  padding: 4px 10px;
  cursor: pointer;
}

.contract-modal-body {
  padding: 12px 14px;
  display: grid;
  gap: 10px;
}

.contract-modal-row {
  display: grid;
  grid-template-columns: 110px 1fr;
  gap: 10px;
  align-items: center;
}

.contract-modal-row .label {
  color: #86909c;
  font-size: 0.78rem;
}

.contract-modal-row .value {
  color: #1d2129;
  font-size: 0.8rem;
  min-width: 0;
  word-break: break-word;
}

.jump-btn {
  justify-self: start;
  border: 1px solid #b45309;
  border-radius: 8px;
  background: rgba(180, 83, 9, 0.1);
  color: #9a3412;
  font-size: 0.76rem;
  padding: 4px 10px;
  cursor: pointer;
}

.jump-btn:hover {
  background: rgba(180, 83, 9, 0.18);
}

@media (max-width: 1180px) {






  .trend-head {
    flex-direction: column;
    align-items: flex-start;
  }



  .ledger {
    height: 420px;
  }

  .trend-chart {
    height: 330px;
  }

  .contract-modal-row {
    grid-template-columns: 1fr;
    gap: 4px;
  }
}
</style>
