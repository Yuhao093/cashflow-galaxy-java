<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import * as echarts from 'echarts';

type OverviewData = {
  summary: {
    inflow: number;
    outflow: number;
    balance: number;
    gravity: number;
  };
  hierarchy: {
    group: string;
    company_count: number;
    bank_count: number;
    account_count: number;
  };
  alerts: {
    account_changes: AccountAlert[];
    surplus_accounts: AccountAlert[];
    deficit_accounts: AccountAlert[];
  };
};

type AccountAlert = {
  tail: string;
  bank_name: string;
  company_short: string;
  inflow?: number;
  outflow?: number;
  net: number;
  tx_count?: number;
  balance?: number;
};

type SmsEvent = {
  id?: number | string;
  status?: string;
  bank?: string;
  tail?: string;
  direction?: 'in' | 'out' | string;
  amount?: number;
  balance?: number;
  tx_date?: string;
  message?: string;
};

type ActiveSmsAlert = {
  eventId: string;
  ts: number;
  bank: string;
  tail: string;
  direction: 'in' | 'out';
  amount: number;
  balance: number;
  txDate: string;
  message: string;
};

type AlertBubbleState = {
  visible: boolean;
  x: number;
  y: number;
  alert: ActiveSmsAlert | null;
};

type SyncProgressData = {
  status: 'idle' | 'syncing' | 'up_to_date' | 'unknown' | string;
  progress_percent: number;
  cursor: {
    id: number;
    update_time: string;
  };
  source_snapshot: {
    max_id: number;
    max_update_time: string;
  };
  synced: {
    total_records: number;
    latest_created_at: string;
    latest_tx_date: string;
  };
  last_state_update_at: string;
  last_run_stats: {
    fetched: number;
    mapped: number;
    inserted: number;
    batches: number;
    updated_at: string;
  };
  history_summary?: {
    runs_24h: number;
    avg_interval_minutes_24h: number;
    last_run_finished_at: string;
  };
};

type ViewState = {
  level: 'root' | 'subgraph' | 'drilldown';
  title: string;
  entityType?: 'company' | 'branch';
  entityId?: string;
  bankName?: string;
  scopeType?: string;
  scopeId?: string;
};

const chartRef = ref<HTMLDivElement | null>(null);
const loading = ref(true);
const loadError = ref('');
const overviewData = ref<OverviewData | null>(null);
const chartOption = ref<echarts.EChartsOption | null>(null);
const baseChartOption = ref<echarts.EChartsOption | null>(null);
const selectedNode = ref<Record<string, any> | null>(null);
const currentView = ref<ViewState>({ level: 'root', title: '集团星云总览' });
const viewStack = ref<ViewState[]>([]);
const activeSmsAlerts = ref<ActiveSmsAlert[]>([]);
const seenSmsKeys = ref<Set<string>>(new Set());
const alertBubble = ref<AlertBubbleState>({ visible: false, x: 0, y: 0, alert: null });
const syncProgress = ref<SyncProgressData | null>(null);
const syncProgressLoading = ref(false);
const syncRunning = ref(false);
const syncActionMessage = ref('');
let chart: echarts.ECharts | null = null;
let smsPollTimer: number | null = null;
let syncPollTimer: number | null = null;
const route = useRoute();
const router = useRouter();

const CASH_SECOND_TITLE = '一、现金流全景分析';
const TREND_THIRD_TITLE = '现金变化趋势分析';
const ALERT_STORAGE_KEY = 'cashflow_alerts_v3';
const ALERT_SEEN_KEY = 'cashflow_alert_seen_ids_v1';
const ALERT_TTL_MS = 24 * 60 * 60 * 1000;
const ALERT_SEEN_TTL_MS = 7 * 24 * 60 * 60 * 1000;
const SYNC_POLL_MS = 15000;

const formatCardWan = (value: number): string => `${Math.round(Number(value || 0) / 10000)}万`;
const formatMetric = (value: number): string => {
  const n = Number(value || 0);
  const abs = Math.abs(n);
  if (abs >= 1e8) return `${(n / 1e8).toFixed(2)}亿`;
  if (abs >= 1e4) return `${Math.round(n / 1e4)}万`;
  return `${Math.round(n)}`;
};

const formatMoney = (value: number): string => {
  const n = Number(value || 0);
  return n.toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
};

const summary = computed(() => overviewData.value?.summary ?? { inflow: 0, outflow: 0, balance: 0, gravity: 0 });
const hierarchy = computed(() => overviewData.value?.hierarchy ?? { group: '演示集团', company_count: 0, bank_count: 0, account_count: 0 });
const smsAlertPreview = computed(() => {
  return [...activeSmsAlerts.value].sort((a, b) => b.ts - a.ts).slice(0, 5);
});

const syncStatusText = computed(() => {
  const status = String(syncProgress.value?.status || 'unknown');
  if (status === 'up_to_date') return '已同步到最新';
  if (status === 'syncing') return '同步进行中';
  if (status === 'idle') return '待触发同步';
  return '状态未知';
});

const latestSyncedRows = computed(() => {
  return Number(syncProgress.value?.last_run_stats?.inserted || 0);
});

const syncHistoryHint = computed(() => {
  const runs = Number(syncProgress.value?.history_summary?.runs_24h || 0);
  const avg = Number(syncProgress.value?.history_summary?.avg_interval_minutes_24h || 0);
  if (runs < 2 || !Number.isFinite(avg) || avg <= 0) return '近24小时样本不足';
  return `近24小时平均同步间隔：约 ${avg.toFixed(1)} 分钟（执行 ${runs} 次）`;
});

const formatDateTime = (raw: string): string => {
  const text = String(raw || '').trim();
  if (!text) return '-';
  return text.replace('T', ' ').slice(0, 19);
};

const getCurrentMonthRange = (): { dateFrom: string; dateTo: string } => {
  const now = new Date();
  const year = now.getFullYear();
  const month = now.getMonth();
  const start = new Date(year, month, 1);
  const end = new Date(year, month + 1, 0);
  const fmt = (d: Date): string => {
    const y = d.getFullYear();
    const m = String(d.getMonth() + 1).padStart(2, '0');
    const day = String(d.getDate()).padStart(2, '0');
    return `${y}-${m}-${day}`;
  };
  return {
    dateFrom: fmt(start),
    dateTo: fmt(end),
  };
};

const buildCurrentMonthQuery = (): string => {
  const { dateFrom, dateTo } = getCurrentMonthRange();
  const q = new URLSearchParams();
  q.set('period', 'month');
  q.set('date_from', dateFrom);
  q.set('date_to', dateTo);
  return q.toString();
};

const alertKeyFromEvent = (ev: SmsEvent): string => {
  return [
    String(ev?.bank || ''),
    String(ev?.tail || ''),
    String(ev?.tx_date || ''),
    String(ev?.direction || ''),
    String(ev?.amount || 0),
    String(ev?.balance || 0)
  ].join('|');
};

const normalizeBankName = (name: string): string => {
  return String(name || '').replace(/[\s\t\n（）()\-_]/g, '').replace(/股份有限公司|有限责任公司/g, '');
};

const bankNameMatch = (left: string, right: string): boolean => {
  const a = normalizeBankName(left);
  const b = normalizeBankName(right);
  if (!a || !b) return false;
  return a === b || a.includes(b) || b.includes(a);
};

type PathCrumb = {
  key: string;
  title: string;
  state: ViewState;
};

const normalizeCrumbTitle = (title: string): string => {
  const t = String(title || '').trim();
  if (!t) return '节点';
  return t.split('·')[0].trim();
};

const pathCrumbs = computed<PathCrumb[]>(() => {
  const chain = [...viewStack.value, currentView.value];
  return chain.map((item, idx) => ({
    key: `${idx}_${item.level}_${item.title}`,
    title: item.level === 'root' ? '演示集团' : normalizeCrumbTitle(item.title),
    state: { ...item }
  }));
});

const currentPathText = computed(() => pathCrumbs.value.map((x) => x.title).join(' / '));

const chartHeadText = computed(() => {
  return `${hierarchy.value.group} / 子公司 ${hierarchy.value.company_count} / 银行 ${hierarchy.value.bank_count} / 账户 ${hierarchy.value.account_count}`;
});

const selectedNodeLines = computed(() => {
  const node = selectedNode.value;
  if (!node) return [] as Array<{ label: string; value: string }>;
  const m = node.metrics || {};
  const rows: Array<{ label: string; value: string }> = [];
  const push = (label: string, value: any) => {
    if (value === undefined || value === null || value === '') return;
    rows.push({ label, value: String(value) });
  };
  push('节点名称', node.name || '-');
  push('节点类型', node.node_type || '-');
  if (m.balance !== undefined) push('余额', formatMetric(m.balance));
  if (m.inflow !== undefined) push('流入', formatMetric(m.inflow));
  if (m.outflow !== undefined) push('流出', formatMetric(m.outflow));
  if (m.net !== undefined) push('净值', formatMetric(m.net));
  push('银行', m.bank_name || node.bank_name);
  push('公司', m.company_short || node.company_short);
  push('账号', m.account_no || node.account_no);
  push('备注', m.remark || node.remark);
  if (m.count !== undefined) push('笔数', m.count);
  return rows;
});

const loadActiveAlerts = (): void => {
  try {
    const raw = localStorage.getItem(ALERT_STORAGE_KEY);
    if (!raw) return;
    const now = Date.now();
    const parsed = JSON.parse(raw) as ActiveSmsAlert[];
    activeSmsAlerts.value = (Array.isArray(parsed) ? parsed : []).filter((x) => now - Number(x?.ts || 0) < ALERT_TTL_MS);
    saveActiveAlerts();
  } catch {
    activeSmsAlerts.value = [];
  }
};

const saveSeenKeys = (): void => {
  try {
    const payload: Record<string, number> = {};
    seenSmsKeys.value.forEach((key) => {
      payload[key] = Date.now();
    });
    localStorage.setItem(ALERT_SEEN_KEY, JSON.stringify(payload));
  } catch {
    // ignore
  }
};

const loadSeenKeys = (): void => {
  try {
    const raw = localStorage.getItem(ALERT_SEEN_KEY);
    if (!raw) return;
    const parsed = JSON.parse(raw) as Record<string, number>;
    const now = Date.now();
    const next = new Set<string>();
    Object.entries(parsed || {}).forEach(([key, ts]) => {
      if (Number(ts) > 0 && now - Number(ts) < ALERT_SEEN_TTL_MS) next.add(key);
    });
    seenSmsKeys.value = next;
    saveSeenKeys();
  } catch {
    // ignore
  }
};

const saveActiveAlerts = (): void => {
  try {
    localStorage.setItem(ALERT_STORAGE_KEY, JSON.stringify(activeSmsAlerts.value));
  } catch {
    // ignore
  }
};

const resolveNodeTail = (node: Record<string, any>): string => {
  const direct = String(node?.account_tail || '').trim();
  if (direct) return direct;
  const accountNo = String(node?.metrics?.account_no || '').trim();
  if (!accountNo) return '';
  return accountNo.replace(/\D/g, '').slice(-4);
};

const resolveScopeFromNode = (node: Record<string, any>): { scopeType?: 'company' | 'branch'; scopeId?: string; scopeTitle?: string } => {
  const rawType = String(
    node?.parent_type ||
    node?.scope_type ||
    node?.metrics?.parent_type ||
    ''
  ).trim();
  const rawId = String(
    node?.parent_id ||
    node?.scope_id ||
    node?.company_id ||
    node?.branch_id ||
    node?.metrics?.parent_id ||
    node?.metrics?.company_id ||
    node?.metrics?.branch_id ||
    ''
  ).trim();

  let scopeType = rawType === 'company' || rawType === 'branch'
    ? (rawType as 'company' | 'branch')
    : undefined;

  let scopeId = rawId || undefined;

  if (scopeId) {
    if (scopeId.startsWith('center_')) {
      const center = scopeId.replace('center_', '');
      if (center.startsWith('company_')) {
        scopeType = 'company';
        scopeId = center.replace('company_', '');
      } else if (center.startsWith('sub_branch_')) {
        scopeType = 'branch';
        scopeId = center.replace('sub_branch_', '');
      } else if (center.startsWith('branch_')) {
        scopeType = 'branch';
        scopeId = center.replace('branch_', '');
      }
    } else if (scopeId.startsWith('company_')) {
      scopeType = 'company';
      scopeId = scopeId.replace('company_', '');
    } else if (scopeId.startsWith('sub_branch_')) {
      scopeType = 'branch';
      scopeId = scopeId.replace('sub_branch_', '');
    } else if (scopeId.startsWith('branch_')) {
      scopeType = 'branch';
      scopeId = scopeId.replace('branch_', '');
    }
  }

  const scopeTitle = String(
    node?.parent_name ||
    node?.branch_name ||
    node?.company_short ||
    node?.full_name ||
    node?.metrics?.company_short ||
    ''
  ).trim() || undefined;

  if (!scopeType || !scopeId) return {};
  return { scopeType, scopeId, scopeTitle };
};

const buildTrendQuery = (state: ViewState, accountNode?: Record<string, any>): Record<string, string> => {
  const query: Record<string, string> = {
    s: CASH_SECOND_TITLE,
    t: TREND_THIRD_TITLE
  };

  if (state.level === 'subgraph') {
    if (state.entityType) query.scope_type = state.entityType;
    if (state.entityId) query.scope_id = state.entityId;
  }

  if (state.level === 'drilldown') {
    if (state.scopeType) query.scope_type = state.scopeType;
    if (state.scopeId) query.scope_id = state.scopeId;
    if (state.bankName) query.bank_name = state.bankName;
  }

  const node = accountNode || selectedNode.value;
  const nodeType = String(node?.node_type || '');
  if (node && (nodeType === 'account' || nodeType === 'acct' || nodeType.startsWith('account'))) {
    const tail = resolveNodeTail(node);
    const bankName = String(node?.bank_name || node?.metrics?.bank_name || '').trim();
    if (tail) query.account_tail = tail;
    if (bankName) query.bank_name = bankName;
  }

  return query;
};

const jumpToTrend = (state: ViewState, accountNode?: Record<string, any>): void => {
  const query = buildTrendQuery(state, accountNode);
  router.push({ path: '/cash-panorama', query });
};

const jumpCurrentPathToTrend = (): void => {
  jumpToTrend(currentView.value);
};

const jumpAlertToTrend = (alert: ActiveSmsAlert): void => {
  const query: Record<string, string> = {
    ...buildTrendQuery(currentView.value),
    bank_name: String(alert?.bank || ''),
    account_tail: String(alert?.tail || '')
  };
  router.push({ path: '/cash-panorama', query });
};

const navigateToCrumb = (idx: number): void => {
  const chain = [...viewStack.value, currentView.value];
  if (idx < 0 || idx >= chain.length) return;
  currentView.value = { ...chain[idx] };
  viewStack.value = chain.slice(0, idx).map((item) => ({ ...item }));
  reloadCurrentView();
};

const latestAlertByTail = (tail: string): ActiveSmsAlert | null => {
  const matched = activeSmsAlerts.value
    .filter((x) => String(x.tail || '') === String(tail || ''))
    .sort((a, b) => b.ts - a.ts);
  return matched[0] || null;
};

const refreshAlertOverlay = (): void => {
  if (!baseChartOption.value || !chart) return;
  chartOption.value = decorateLegacyOption(baseChartOption.value as Record<string, any>, overviewData.value as OverviewData);
  chart.setOption(chartOption.value, false, true);
};

const pollSmsAlerts = async (): Promise<void> => {
  try {
    const base = import.meta.env.VITE_API_BASE ?? '';
    const resp = await fetch(`${base}/api/v1/sms/events?limit=20`, { credentials: 'include' });
    if (!resp.ok) return;
    const payload = await resp.json();
    if (payload?.code !== 0) return;
    const rows: SmsEvent[] = Array.isArray(payload?.data?.events)
      ? payload.data.events
      : (Array.isArray(payload?.events) ? payload.events : []);

    const incoming: ActiveSmsAlert[] = [];
    rows.forEach((ev) => {
      if (String(ev?.status || '') !== 'success') return;
      const key = alertKeyFromEvent(ev);
      if (!key) return;
      if (seenSmsKeys.value.has(key)) return;
      seenSmsKeys.value.add(key);
      incoming.push({
        eventId: String(ev?.id || key),
        ts: Date.now(),
        bank: String(ev?.bank || ''),
        tail: String(ev?.tail || ''),
        direction: String(ev?.direction || 'in') === 'out' ? 'out' : 'in',
        amount: Number(ev?.amount || 0),
        balance: Number(ev?.balance || 0),
        txDate: String(ev?.tx_date || ''),
        message: String(ev?.message || '')
      });
    });

    if (!incoming.length) {
      saveSeenKeys();
      return;
    }

    activeSmsAlerts.value = [...activeSmsAlerts.value, ...incoming].filter((x) => String(x.tail || '').trim());
    saveSeenKeys();
    saveActiveAlerts();
    refreshAlertOverlay();
  } catch {
    // ignore polling errors
  }
};

const fetchSyncProgress = async (): Promise<void> => {
  syncProgressLoading.value = true;
  try {
    const base = import.meta.env.VITE_API_BASE ?? '';
    const resp = await fetch(`${base}/api/v1/sms/sync-progress`, { credentials: 'include' });
    if (!resp.ok) return;
    const payload = await resp.json();
    if (payload?.code !== 0) return;
    syncProgress.value = payload?.data || null;
  } catch {
    // ignore polling errors
  } finally {
    syncProgressLoading.value = false;
  }
};

const triggerSync = async (): Promise<void> => {
  if (syncRunning.value) return;
  syncRunning.value = true;
  syncActionMessage.value = '正在推进本地模拟同步游标...';
  try {
    const base = import.meta.env.VITE_API_BASE ?? '';
    const resp = await fetch(`${base}/api/v1/sms/sync/run`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ dry_run: false })
    });
    const payload = await resp.json();
    if (!resp.ok || payload?.code !== 0) {
      throw new Error(payload?.message || '同步执行失败');
    }
    syncProgress.value = payload?.data?.progress || payload?.data || syncProgress.value;
    const inserted = Number(payload?.data?.run?.inserted ?? payload?.data?.last_run_stats?.inserted ?? 0);
    syncActionMessage.value = inserted > 0 ? `本次模拟同步完成，推进${inserted}条记录。` : '游标已是最新，未发现待同步记录。';
    await fetchSyncProgress();
  } catch (error) {
    syncActionMessage.value = error instanceof Error ? error.message : '同步执行失败';
  } finally {
    syncRunning.value = false;
  }
};

const showAlertBubble = (alert: ActiveSmsAlert, evt?: MouseEvent): void => {
  const x = evt?.clientX ?? Math.round(window.innerWidth / 2);
  const y = evt?.clientY ?? Math.round(window.innerHeight / 2);
  alertBubble.value = {
    visible: true,
    x: Math.min(x + 14, window.innerWidth - 280),
    y: Math.min(y - 10, window.innerHeight - 240),
    alert
  };
};

const hideAlertBubble = (): void => {
  alertBubble.value.visible = false;
  alertBubble.value.alert = null;
};

const onDocumentClick = (ev: MouseEvent): void => {
  const bubbleEl = document.getElementById('alertConfirmPanel');
  if (!bubbleEl || !alertBubble.value.visible) return;
  if (ev.target instanceof Node && bubbleEl.contains(ev.target)) return;
  hideAlertBubble();
};

const confirmAlertByTail = (tail: string): void => {
  const target = latestAlertByTail(tail);
  if (!target) return;
  activeSmsAlerts.value = activeSmsAlerts.value.filter((x) => x.eventId !== target.eventId);
  saveActiveAlerts();
  hideAlertBubble();
  refreshAlertOverlay();
};

const stabilizeGraphLayout = (series: Record<string, any>): void => {
  series.layout = 'force';
  series.animation = false;
  series.animationDuration = 0;
  series.animationDurationUpdate = 0;
  series.roam = true;
  series.draggable = true;
  series.scaleLimit = { min: 0.45, max: 2.2 };
  series.labelLayout = { ...(series.labelLayout || {}), moveOverlap: 'shiftY' };
  series.left = 72;
  series.right = 72;
  series.top = 82;
  series.bottom = 72;
  series.zoom = 0.92;
  series.force = {
    initLayout: 'circular',
    repulsion: 360,
    gravity: 0.09,
    edgeLength: [62, 122],
    friction: 0.55,
    layoutAnimation: false
  };
  series.lineStyle = {
    ...(series.lineStyle || {}),
    color: '#c9cdd4',
    width: 1.2,
    opacity: 0.62,
    curveness: 0.08
  };
  series.emphasis = {
    ...(series.emphasis || {}),
    scale: 1.08,
    focus: 'adjacency'
  };

  const nodes = Array.isArray(series.data) ? series.data : [];
  nodes.forEach((node: Record<string, any>) => {
    if (node?.node_type !== 'account') return;
    node.label = {
      ...(node.label || {}),
      show: true,
      position: 'bottom',
      fontSize: 10,
      color: '#4e5969'
    };
  });
};

const decorateLegacyOption = (rawOption: Record<string, any>, data: OverviewData): echarts.EChartsOption => {
  const option = JSON.parse(JSON.stringify(rawOption || {}));
  option.backgroundColor = '#ffffff';

  if (option.legend) {
    const legends = Array.isArray(option.legend) ? option.legend : [option.legend];
    legends.forEach((legend: any) => {
      legend.textStyle = { ...(legend.textStyle || {}), color: '#4e5969' };
      legend.inactiveColor = '#c9cdd4';
    });
  }

  const setAxisTextColor = (obj: any) => {
    if (!obj) return;
    if (obj.axisLabel) obj.axisLabel.color = '#86909c';
    if (obj.nameTextStyle) obj.nameTextStyle.color = '#86909c';
    if (obj.axisLine?.lineStyle) obj.axisLine.lineStyle.color = '#e5e6eb';
    if (obj.splitLine?.lineStyle) obj.splitLine.lineStyle.color = '#f2f3f5';
  };

  if (Array.isArray(option.xAxis)) option.xAxis.forEach(setAxisTextColor);
  else setAxisTextColor(option.xAxis);
  if (Array.isArray(option.yAxis)) option.yAxis.forEach(setAxisTextColor);
  else setAxisTextColor(option.yAxis);

  const series = Array.isArray(option.series) ? option.series[0] : null;
  if (!series || series.type !== 'graph') return option as echarts.EChartsOption;

  stabilizeGraphLayout(series);

  const nodes = Array.isArray(series.data) ? series.data : [];
  const links = Array.isArray(series.links) ? series.links : [];

  const lightTypeColor = (node: Record<string, any>): string => {
    const net = Number(node?.metrics?.net ?? node?.net ?? 0);
    if (node?.node_type === 'root') return net < 0 ? '#bd655c' : '#436caa';
    if (node?.node_type === 'company') return '#7292c9';
    if (node?.node_type === 'branch') return '#0fb5b0';
    if (node?.node_type === 'bank') return '#8677a9';
    if (node?.node_type === 'account') return net < 0 ? '#f76560' : '#6aa1ff';
    return '#86909c';
  };

  if (Array.isArray(series.categories)) {
    const categoryColor = (name: string): string => {
      const text = String(name || '');
      if (text.includes('集团')) return '#436caa';
      if (text.includes('子公司') || text.includes('公司')) return '#7292c9';
      if (text.includes('分部')) return '#0fb5b0';
      if (text.includes('银行')) return '#8677a9';
      if (text.includes('亏损')) return '#bd655c';
      if (text.includes('盈余')) return '#6aa1ff';
      return '#86909c';
    };
    series.categories = series.categories.map((category: Record<string, any>) => ({
      ...category,
      itemStyle: { ...(category.itemStyle || {}), color: categoryColor(category.name) }
    }));
  }

  nodes.forEach((node: Record<string, any>) => {
    node.label = {
      ...(node.label || {}),
      color: node?.node_type === 'account' ? '#4e5969' : '#1d2129'
    };
    node.itemStyle = {
      ...(node.itemStyle || {}),
      color: lightTypeColor(node),
      borderColor: '#ffffff',
      borderWidth: 1.5,
      shadowBlur: 0,
      shadowColor: 'transparent'
    };
  });

  links.forEach((link: Record<string, any>) => {
    link.lineStyle = {
      ...(link.lineStyle || {}),
      color: '#c9cdd4',
      opacity: 0.58,
      shadowBlur: 0,
      shadowColor: 'transparent'
    };
  });

  const parentByChild = new Map<string, string>();
  links.forEach((link: Record<string, any>) => {
    const source = String(link?.source || '');
    const target = String(link?.target || '');
    if (!source || !target) return;
    parentByChild.set(target, source);
  });

  const alertTailMeta = new Map<string, { direction: 'in' | 'out'; bank: string }>();
  activeSmsAlerts.value.forEach((row) => {
    const tail = String(row?.tail || '').trim();
    if (!tail) return;
    alertTailMeta.set(tail, {
      direction: row?.direction === 'out' ? 'out' : 'in',
      bank: String(row?.bank || '')
    });
  });

  const alertNodeIds = new Set<string>();
  const alertEdgeKeys = new Set<string>();
  const alertDirectionByNodeId = new Map<string, 'in' | 'out'>();
  const alertDirectionByEdgeKey = new Map<string, 'in' | 'out'>();

  alertTailMeta.forEach((meta, tail) => {
    const accountNodes = nodes.filter((node: Record<string, any>) => {
      const nodeTail = resolveNodeTail(node);
      if (nodeTail !== tail) return false;
      const nodeBank = String(node?.bank_name || node?.metrics?.bank_name || '').trim();
      if (!meta.bank) return true;
      return bankNameMatch(nodeBank, meta.bank);
    });
    accountNodes.forEach((accountNode: Record<string, any>) => {
      let currentId = String(accountNode?.id || '');
      let guard = 0;
      while (currentId && guard < 20) {
        alertNodeIds.add(currentId);
        if (!alertDirectionByNodeId.has(currentId)) alertDirectionByNodeId.set(currentId, meta.direction);
        const parent = parentByChild.get(currentId);
        if (!parent) break;
        const edgeKey = `${parent}|${currentId}`;
        alertEdgeKeys.add(edgeKey);
        if (!alertDirectionByEdgeKey.has(edgeKey)) alertDirectionByEdgeKey.set(edgeKey, meta.direction);
        currentId = parent;
        guard += 1;
      }
    });
  });

  series.data = nodes.map((node: Record<string, any>) => {
    const id = String(node?.id || '');
    const isAlert = alertNodeIds.has(id);
    if (!isAlert) return { ...node, isAlertNode: false };
    const direction = alertDirectionByNodeId.get(id) || 'in';
    const alertStyle = direction === 'out'
      ? { color: '#ff7d00', shadowBlur: 12, shadowColor: 'rgba(255, 125, 0, 0.28)' }
      : { color: '#f7ba1e', shadowBlur: 12, shadowColor: 'rgba(247, 186, 30, 0.32)' };
    const fallbackStyle = node?.itemStyle || {};
    const finalStyle = { ...fallbackStyle, ...alertStyle };
    return {
      ...node,
      isAlertNode: true,
      alertDirection: direction,
      itemStyle: finalStyle
    };
  });

  series.links = links.map((link: Record<string, any>) => {
    const source = String(link?.source || '');
    const target = String(link?.target || '');
    const edgeKey = `${source}|${target}`;
    const isAlert = alertEdgeKeys.has(edgeKey);
    if (!isAlert) return { ...link, isAlertPath: false };
    const direction = alertDirectionByEdgeKey.get(edgeKey) || 'in';
    const alertLine = direction === 'out'
      ? { color: '#ff7d00', width: 3, opacity: 0.95, shadowBlur: 8, shadowColor: 'rgba(255, 125, 0, 0.22)' }
      : { color: '#f7ba1e', width: 3, opacity: 0.95, shadowBlur: 8, shadowColor: 'rgba(247, 186, 30, 0.24)' };
    const fallbackLine = link?.lineStyle || {};
    const finalLine = { ...fallbackLine, ...alertLine };
    return {
      ...link,
      isAlertPath: true,
      alertDirection: direction,
      lineStyle: finalLine
    };
  });

  option.tooltip = option.tooltip || {};
  option.tooltip.backgroundColor = 'rgba(255, 255, 255, 0.98)';
  option.tooltip.borderColor = '#e5e6eb';
  option.tooltip.borderWidth = 1;
  option.tooltip.textStyle = { color: '#1d2129' };
  option.tooltip.extraCssText = 'box-shadow: 0 8px 24px rgba(29, 33, 41, 0.12); border-radius: 8px;';
  option.tooltip.formatter = (p: any) => {
    if (p?.dataType === 'edge') {
      if (!p?.data?.isAlertPath) return '';
      const dirText = p?.data?.alertDirection === 'out' ? '净流出风险路径' : '净流入异动路径';
      return `<b>警醒路径提示</b><br/>${p?.data?.source} → ${p?.data?.target}<br/>${dirText}`;
    }

    const d = p?.data || {};
    const m = d?.metrics || {};
    const title = (d?.node_type === 'bank' && (m?.bank_name || d?.bank_name)) ? (m?.bank_name || d?.bank_name) : d?.name;
    const lines = [`<b>${title || ''}</b>`];
    if (m?.balance !== undefined) lines.push(`余额: <b style="color:#d46b08">${formatMetric(m.balance)}</b>`);
    if (m?.inflow !== undefined) lines.push(`流入: <span style="color:#165dff">${formatMetric(m.inflow)}</span>`);
    if (m?.outflow !== undefined) lines.push(`流出: <span style="color:#f53f3f">${formatMetric(m.outflow)}</span>`);
    if (m?.net !== undefined) lines.push(`净值: <span style="color:${Number(m.net) < 0 ? '#bd655c' : '#436caa'}">${formatMetric(m.net)}</span>`);
    if (m?.bank_name) lines.push(`银行: ${m.bank_name}`);
    if (m?.company_short) lines.push(`公司: <span style="color:#4e5969">${m.company_short}</span>`);
    if (m?.remark) lines.push(`备注: ${String(m.remark)}`);
    if (m?.account_no) lines.push(`账号: ${m.account_no}`);
    if (m?.count !== undefined) lines.push(`笔数: ${m.count}`);
    if (d?.isAlertNode) lines.push(`<span style="color:${d?.alertDirection === 'out' ? '#ff7d00' : '#d4a017'}">异动路径节点</span>`);
    return lines.join('<br/>');
  };

  series.focusNodeAdjacency = true;
  series.emphasis = {
    ...(series.emphasis || {}),
    focus: 'adjacency',
    lineStyle: {
      ...((series.emphasis && series.emphasis.lineStyle) || {}),
      width: 3
    }
  };

  return option as echarts.EChartsOption;
};

const renderChart = () => {
  if (!chartRef.value || !chartOption.value) return;
  if (chart && chart.getDom() !== chartRef.value) {
    chart.dispose();
    chart = null;
  }
  if (!chart) chart = echarts.init(chartRef.value);
  chart.setOption(chartOption.value, true);
  chart.off('click');
  chart.off('mouseover');
  chart.on('click', (params: any) => {
    if (params?.dataType !== 'node') return;
    const node = params?.data || {};
    selectedNode.value = node;

    const nodeType = String(node?.node_type || '');
    const bankName = String(node?.bank_name || node?.metrics?.bank_name || node?.name || '').trim();
    if ((nodeType === 'company' || nodeType === 'comp_root') && node?.company_id) {
      drillToSubgraph('company', String(node.company_id), String(node?.full_name || node?.name || '公司子图'));
      return;
    }
    if ((nodeType === 'branch' || nodeType === 'branch_root') && node?.branch_id) {
      drillToSubgraph('branch', String(node.branch_id), String(node?.branch_name || node?.name || '分部子图'));
      return;
    }
    if (nodeType === 'bank' && bankName) {
      const fallbackScopeType = currentView.value.level === 'subgraph' ? String(currentView.value.entityType || '') : '';
      const fallbackScopeId = currentView.value.level === 'subgraph' ? String(currentView.value.entityId || '') : '';
      const scopeFromNode = resolveScopeFromNode(node);
      const drilldownScopeType = currentView.value.level === 'drilldown' ? String(currentView.value.scopeType || '') : '';
      const drilldownScopeId = currentView.value.level === 'drilldown' ? String(currentView.value.scopeId || '') : '';
      const finalScopeType = String(scopeFromNode.scopeType || node?.parent_type || drilldownScopeType || fallbackScopeType || '');
      const finalScopeId = String(scopeFromNode.scopeId || node?.parent_id || drilldownScopeId || fallbackScopeId || '');

      if (currentView.value.level === 'root' && finalScopeType && finalScopeId) {
        viewStack.value.push({ ...currentView.value });
        currentView.value = {
          level: 'subgraph',
          entityType: finalScopeType as 'company' | 'branch',
          entityId: finalScopeId,
          title: scopeFromNode.scopeTitle || `${finalScopeType}-${finalScopeId}`
        };
      }

      drillToBank(
        bankName,
        finalScopeType,
        finalScopeId,
        bankName
      );
      return;
    }

    if (nodeType === 'account' || nodeType === 'acct' || nodeType.startsWith('account')) {
      jumpToTrend(currentView.value, node);
    }
  });

  chart.on('mouseover', (params: any) => {
    if (params?.dataType !== 'node') return;
    const node = params?.data || {};
    const nodeType = String(node?.node_type || '');
    if (!(nodeType === 'account' || nodeType === 'acct' || nodeType.startsWith('account'))) return;
    const tail = resolveNodeTail(node);
    if (!tail) return;
    const alert = latestAlertByTail(tail);
    if (!alert) return;
    const evt = params?.event?.event as MouseEvent | undefined;
    showAlertBubble(alert, evt);
  });
};

const onResize = () => chart?.resize();

const fetchOverview = async (): Promise<void> => {
  const base = import.meta.env.VITE_API_BASE ?? '';
  const url = `${base}/api/v1/galaxy/overview?${buildCurrentMonthQuery()}`;
  const resp = await fetch(url, { credentials: 'include' });
  if (!resp.ok) throw new Error(`overview HTTP ${resp.status}`);
  const payload = await resp.json();
  if (payload?.code !== 0 || !payload?.data) throw new Error('总览数据格式不正确');
  overviewData.value = payload.data as OverviewData;
};

const loadRootOption = async (): Promise<void> => {
  const base = import.meta.env.VITE_API_BASE ?? '';
  const { dateFrom, dateTo } = getCurrentMonthRange();
  const q = new URLSearchParams();
  q.set('date_from', dateFrom);
  q.set('date_to', dateTo);
  const url = `${base}/api/v1/galaxy/legacy-option?${q.toString()}`;
  const resp = await fetch(url, { credentials: 'include' });
  if (!resp.ok) throw new Error(`legacy option HTTP ${resp.status}`);
  const payload = await resp.json();
  if (payload?.code !== 0 || !payload?.data?.option) throw new Error('星云 option 数据格式不正确');
  baseChartOption.value = JSON.parse(JSON.stringify(payload.data.option || {}));
  chartOption.value = decorateLegacyOption(baseChartOption.value as Record<string, any>, overviewData.value as OverviewData);
};

const loadSubgraphOption = async (entityType: 'company' | 'branch', entityId: string): Promise<void> => {
  const base = import.meta.env.VITE_API_BASE ?? '';
  const { dateFrom, dateTo } = getCurrentMonthRange();
  const q = new URLSearchParams();
  q.set('date_from', dateFrom);
  q.set('date_to', dateTo);
  const url = `${base}/api/v1/galaxy/subgraph/${encodeURIComponent(entityType)}/${encodeURIComponent(entityId)}?${q.toString()}`;
  const resp = await fetch(url, { credentials: 'include' });
  if (!resp.ok) throw new Error(`subgraph HTTP ${resp.status}`);
  const payload = await resp.json();
  if (payload?.code !== 0 || !payload?.data?.option) throw new Error('子图 option 数据格式不正确');
  baseChartOption.value = JSON.parse(JSON.stringify(payload.data.option || {}));
  chartOption.value = decorateLegacyOption(baseChartOption.value as Record<string, any>, overviewData.value as OverviewData);
};

const loadDrilldownOption = async (bankName: string, scopeType?: string, scopeId?: string): Promise<void> => {
  const base = import.meta.env.VITE_API_BASE ?? '';
  const { dateFrom, dateTo } = getCurrentMonthRange();
  const q = new URLSearchParams();
  if (scopeType) q.set('scope_type', scopeType);
  if (scopeId) q.set('scope_id', scopeId);
  q.set('date_from', dateFrom);
  q.set('date_to', dateTo);
  const url = `${base}/api/v1/galaxy/drilldown/${encodeURIComponent(bankName)}${q.toString() ? `?${q.toString()}` : ''}`;
  const resp = await fetch(url, { credentials: 'include' });
  if (!resp.ok) throw new Error(`drilldown HTTP ${resp.status}`);
  const payload = await resp.json();
  if (payload?.code !== 0 || !payload?.data?.option) throw new Error('下钻 option 数据格式不正确');
  baseChartOption.value = JSON.parse(JSON.stringify(payload.data.option || {}));
  chartOption.value = decorateLegacyOption(baseChartOption.value as Record<string, any>, overviewData.value as OverviewData);
};

const reloadCurrentView = async (): Promise<void> => {
  loading.value = true;
  loadError.value = '';
  selectedNode.value = null;
  try {
    await fetchOverview();
    if (currentView.value.level === 'root') {
      await loadRootOption();
    } else if (currentView.value.level === 'subgraph') {
      await loadSubgraphOption(currentView.value.entityType as 'company' | 'branch', String(currentView.value.entityId || ''));
    } else {
      await loadDrilldownOption(
        String(currentView.value.bankName || ''),
        currentView.value.scopeType,
        currentView.value.scopeId
      );
    }
  } catch {
    loadError.value = '星云图数据加载失败，请检查后端服务、company_structure 与数据库连接。';
    chartOption.value = null;
  } finally {
    loading.value = false;
    await nextTick();
    if (!loadError.value && chartOption.value) renderChart();
  }
};

const drillToSubgraph = (entityType: 'company' | 'branch', entityId: string, title: string): void => {
  viewStack.value.push({ ...currentView.value });
  currentView.value = {
    level: 'subgraph',
    entityType,
    entityId,
    title: `${title}`
  };
  reloadCurrentView();
};

const drillToBank = (bankName: string, scopeType?: string, scopeId?: string, title?: string): void => {
  if (
    currentView.value.level === 'drilldown' &&
    String(currentView.value.bankName || '') === String(bankName || '') &&
    String(currentView.value.scopeType || '') === String(scopeType || '') &&
    String(currentView.value.scopeId || '') === String(scopeId || '')
  ) {
    return;
  }
  viewStack.value.push({ ...currentView.value });
  currentView.value = {
    level: 'drilldown',
    bankName,
    scopeType,
    scopeId,
    title: `${title || bankName}`
  };
  reloadCurrentView();
};

const goBack = (): void => {
  if (!viewStack.value.length) return;
  currentView.value = viewStack.value.pop() as ViewState;
  reloadCurrentView();
};

const goRoot = (): void => {
  viewStack.value = [];
  currentView.value = { level: 'root', title: '集团星云总览' };
  reloadCurrentView();
};

onMounted(async () => {
  loadSeenKeys();
  loadActiveAlerts();
  await reloadCurrentView();
  await pollSmsAlerts();
  await fetchSyncProgress();
  smsPollTimer = window.setInterval(() => {
    pollSmsAlerts();
  }, 5000);
  syncPollTimer = window.setInterval(() => {
    fetchSyncProgress();
  }, SYNC_POLL_MS);
  window.addEventListener('resize', onResize);
  document.addEventListener('click', onDocumentClick);
});

onBeforeUnmount(() => {
  window.removeEventListener('resize', onResize);
  document.removeEventListener('click', onDocumentClick);
  if (smsPollTimer) {
    window.clearInterval(smsPollTimer);
    smsPollTimer = null;
  }
  if (syncPollTimer) {
    window.clearInterval(syncPollTimer);
    syncPollTimer = null;
  }
  chart?.dispose();
  chart = null;
});
</script>

<template>
  <section class="galaxy-overview">
    <div class="chart-wrap card-section">
      <header class="overview-header in-chart">
        <div>
          <h5>现金流分布总览（星云图）</h5>
          <p>{{ chartHeadText }}</p>
        </div>
        <div class="toolbar-actions">
          <button v-if="currentView.level !== 'root'" type="button" class="refresh-btn" @click="goBack">返回上一级</button>
          <button v-if="currentView.level !== 'root'" type="button" class="refresh-btn" @click="goRoot">回到总览</button>
          <button type="button" class="refresh-btn" @click="reloadCurrentView">刷新数据</button>
        </div>
      </header>
      <div class="chart-strip">
        <div class="strip-item">
          <span>流入</span>
          <strong class="positive">{{ formatCardWan(summary.inflow) }}</strong>
        </div>
        <div class="strip-item">
          <span>流出</span>
          <strong class="negative">{{ formatCardWan(summary.outflow) }}</strong>
        </div>
        <div class="strip-item">
          <span>余额</span>
          <strong>{{ formatCardWan(summary.balance) }}</strong>
        </div>
        <div class="strip-item">
          <span>净现金流</span>
          <strong :class="summary.gravity < 0 ? 'negative' : 'positive'">{{ formatCardWan(summary.gravity) }}</strong>
        </div>
      </div>

      <div class="chart-path-card">
        <div class="breadcrumb-wrap">
          <div class="crumbs">
            <template v-for="(crumb, idx) in pathCrumbs" :key="crumb.key">
              <button type="button" class="crumb-link" @click="navigateToCrumb(idx)">{{ crumb.title }}</button>
              <span v-if="idx < pathCrumbs.length - 1" class="crumb-sep">></span>
            </template>
          </div>
        </div>
        <button type="button" class="trend-jump-btn" @click="jumpCurrentPathToTrend">跳转趋势图</button>
      </div>

      <div ref="chartRef" class="galaxy-chart" />
      <div
        v-if="alertBubble.visible && alertBubble.alert"
        id="alertConfirmPanel"
        class="alert-confirm"
        :style="{ left: `${alertBubble.x}px`, top: `${alertBubble.y}px` }"
      >
        <div class="ac-title">新收支 · {{ alertBubble.alert.bank }} ****{{ alertBubble.alert.tail }}</div>
        <div class="ac-row">日期：{{ alertBubble.alert.txDate || '-' }}</div>
        <div class="ac-row">
          方向：
          <span :class="alertBubble.alert.direction === 'out' ? 'ac-out' : 'ac-in'">
            {{ alertBubble.alert.direction === 'out' ? '↓ 支出' : '↑ 收入' }}
          </span>
        </div>
        <div class="ac-row">金额：<span class="ac-amt">¥{{ formatMoney(alertBubble.alert.amount) }}</span></div>
        <div class="ac-row">余额：{{ formatMoney(alertBubble.alert.balance) }}</div>
        <a class="ac-link" @click.prevent="jumpAlertToTrend(alertBubble.alert)">查看趋势</a>
        <button type="button" class="ac-btn" @click="confirmAlertByTail(alertBubble.alert.tail)">✓ 已知晓（消除提醒）</button>
      </div>
      <div v-if="loading" class="state-box overlay">正在加载数据库星云图数据...</div>
      <div v-else-if="loadError" class="state-box error overlay">{{ loadError }}</div>
    </div>

    <section class="subfeature-stack">
      <article class="feature-card card-section sync-card">
        <h6>本地流水同步进度</h6>
        <ul>
          <li>最近同步条数：{{ latestSyncedRows }} 条</li>
          <li>数据库更新时间：{{ formatDateTime(syncProgress?.synced?.latest_created_at || '') }}</li>
          <li>同步时间：{{ formatDateTime(syncProgress?.last_state_update_at || '') }}</li>
          <li>同步状态：{{ syncStatusText }}</li>
          <li>{{ syncHistoryHint }}</li>
        </ul>
        <p v-if="syncProgressLoading" class="sync-hint">同步进度读取中...</p>
        <div class="sync-actions">
          <button type="button" class="sync-run-btn" :disabled="syncRunning" @click="triggerSync">
            {{ syncRunning ? '同步中...' : '执行模拟增量同步' }}
          </button>
          <span v-if="syncActionMessage" class="sync-action-msg">{{ syncActionMessage }}</span>
        </div>
      </article>
      <article class="feature-card card-section">
        <h6>短信警醒提醒</h6>
        <ul>
          <li v-if="!smsAlertPreview.length">暂无待确认提醒</li>
          <li v-for="row in smsAlertPreview" :key="`${row.eventId}_${row.tail}`">
            {{ row.bank || '-' }} / ****{{ row.tail }} / {{ row.direction === 'out' ? '支出' : '收入' }} ¥{{ formatMoney(row.amount) }}
          </li>
        </ul>
      </article>
    </section>
    <section v-if="selectedNode && selectedNodeLines.length" class="node-info card-section">
      <h6>节点信息</h6>
      <div class="node-grid">
        <article v-for="row in selectedNodeLines" :key="row.label">
          <span>{{ row.label }}</span>
          <strong>{{ row.value }}</strong>
        </article>
      </div>
    </section>
  </section>
</template>

<style scoped>
.galaxy-overview {
  margin-top: 12px;
  padding: 0;
  display: grid;
  gap: 12px;
}

.card-section {
  border-radius: 4px;
  border: 1px solid #e2e8f0;
  background: #ffffff;
  padding: 12px;
}

.overview-header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
  padding: 0;
}

.overview-header.in-chart {
  padding: 0;
  margin-bottom: 10px;
}

.overview-header h5 {
  margin: 0;
  color: #0f172a;
  font-size: 1rem;
}

.overview-header p {
  margin-top: 4px;
  color: #64748b;
  font-size: 0.82rem;
}

.chart-path-card {
  margin-top: 8px;
  padding: 8px 10px;
  border: 1px solid #e2e8f0;
  border-radius: 4px;
  background: #ffffff;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
}

.toolbar-actions {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
  justify-content: flex-end;
}

.refresh-btn {
  border: 1px solid #cbd5e1;
  border-radius: 10px;
  padding: 6px 10px;
  background: #fff;
  color: #334155;
  cursor: pointer;
}

.positive {
  color: var(--income);
}

.negative {
  color: var(--expense);
}

.view-strip {
  padding: 8px 10px;
}

.breadcrumb-wrap {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
}

.crumbs {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}

.crumb-link,
.trend-jump-btn {
  border-radius: 8px;
  border: 1px solid #cbd5e1;
  background: #fff;
  color: #334155;
  padding: 4px 8px;
  font-size: 0.78rem;
  cursor: pointer;
}

.trend-jump-btn {
  border-color: color-mix(in srgb, var(--accent, #0ea5e9) 58%, #93c5fd);
  color: color-mix(in srgb, var(--accent, #0ea5e9) 85%, #0f172a);
  background: color-mix(in srgb, var(--accent, #0ea5e9) 12%, white);
}

.crumb-sep {
  color: #94a3b8;
  font-size: 0.78rem;
}

.subfeature-stack {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
}

.feature-card {
  min-height: 92px;
}

.feature-card h6 {
  margin: 0;
  color: #0f172a;
  font-size: 0.84rem;
}

.feature-card p,
.feature-card li {
  margin: 6px 0 0;
  color: #475569;
  font-size: 0.8rem;
  line-height: 1.45;
}

.feature-card ul {
  margin: 0;
  padding-left: 1.05rem;
}


.sync-card .sync-hint {
  margin-top: 8px;
  color: #64748b;
  font-size: 0.76rem;
}

.sync-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  margin-top: 10px;
}

.sync-run-btn {
  border: 0;
  border-radius: 8px;
  padding: 6px 12px;
  background: #2563eb;
  color: #fff;
  font-size: 0.78rem;
  cursor: pointer;
}

.sync-run-btn:disabled {
  cursor: not-allowed;
  background: #94a3b8;
}

.sync-action-msg {
  color: #64748b;
  font-size: 0.76rem;
}

.state-box {
  margin-top: 12px;
  border-radius: 4px;
  padding: 12px;
  color: #475569;
  border: 1px solid #e2e8f0;
  background: #ffffff;
}

.state-box.error {
  color: #cb2634;
  border-color: #fbaca3;
  background: #fff7f6;
}

.chart-wrap {
  position: relative;
}

.chart-strip {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 8px;
  margin-bottom: 10px;
}

.strip-item {
  border: 1px solid #e2e8f0;
  border-radius: 4px;
  background: #fbfdff;
  padding: 8px;
}

.strip-item span {
  color: #64748b;
  font-size: 0.76rem;
}

.strip-item strong {
  display: block;
  margin-top: 4px;
  color: #0f172a;
  font-size: 0.95rem;
}

.state-box.overlay {
  position: absolute;
  inset: 0;
  margin-top: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  text-align: center;
  backdrop-filter: blur(2px);
}

.galaxy-chart {
  width: 100%;
  height: 640px;
  min-height: 560px;
  border: 1px solid #e5e6eb;
  border-radius: 8px;
  overflow: hidden;
  background: #ffffff;
}

.galaxy-chart :deep(canvas) {
  border-radius: 4px;
}

.alert-confirm {
  position: fixed;
  z-index: 12000;
  width: 248px;
  border-radius: 8px;
  border: 1px solid #e5e6eb;
  background: #ffffff;
  box-shadow: 0 12px 32px rgba(29, 33, 41, 0.16);
  color: #1d2129;
  padding: 13px 16px;
  font-size: 12px;
}

.alert-confirm .ac-title {
  font-weight: 600;
  color: #165dff;
  margin-bottom: 8px;
  font-size: 13px;
}

.alert-confirm .ac-row {
  margin: 3px 0;
  line-height: 1.6;
}

.alert-confirm .ac-in {
  color: #165dff;
  font-weight: 600;
}

.alert-confirm .ac-out {
  color: #f53f3f;
  font-weight: 600;
}

.alert-confirm .ac-amt {
  color: #d46b08;
  font-weight: 700;
}

.alert-confirm .ac-link {
  display: block;
  margin-top: 6px;
  color: #165dff;
  text-decoration: none;
  cursor: pointer;
  font-size: 11px;
}

.alert-confirm .ac-btn {
  width: 100%;
  margin-top: 10px;
  padding: 6px 0;
  border-radius: 6px;
  border: 1px solid #bedaff;
  background: #e8f3ff;
  color: #165dff;
  cursor: pointer;
  font-size: 12px;
}

.alert-confirm .ac-btn:hover {
  background: #d1e4ff;
}

.node-info {
  margin-top: 0;
}

.node-info h6 {
  margin: 0;
  color: #0f172a;
  font-size: 0.9rem;
}

.node-grid {
  margin-top: 8px;
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px;
}

.node-grid article {
  border: 1px solid #e2e8f0;
  border-radius: 4px;
  padding: 8px;
  background: #fbfdff;
}

.node-grid span {
  color: #64748b;
  font-size: 0.76rem;
}

.node-grid strong {
  display: block;
  margin-top: 4px;
  color: #0f172a;
  font-size: 0.87rem;
  line-height: 1.4;
}

@media (max-width: 1180px) {
  .chart-strip,
  .node-grid,
  .subfeature-stack {
    grid-template-columns: 1fr;
  }

  .galaxy-chart {
    height: 460px;
    min-height: 420px;
  }
}
</style>
