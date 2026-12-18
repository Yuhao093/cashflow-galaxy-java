<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';

type GroupRow = {
  group_key: string;
  group_label: string;
  item_count: number;
  contract_count: number;
  supplier_count: number;
  total_amount: number;
  pending_amount: number;
  overdue_amount: number;
  paid_amount: number;
};

type DetailRow = {
  contract_id: number;
  contract_title: string;
  project_name: string;
  supplier_name: string;
  contract_category: string;
  contract_lifecycle: string;
  bill_id: number;
  amount: number;
  remark: string;
  pay_date?: string | null;
  days_to_pay: number;
  overdue_days: number;
  item_lifecycle: string;
  priority: string;
  priority_score: number;
  priority_reason: string;
  strategic_supplier: boolean;
  group_key: string;
};

type Summary = {
  contract_count: number;
  supplier_count: number;
  item_count: number;
  total_payable_amount: number;
  pending_amount: number;
  overdue_amount: number;
  paid_amount: number;
  due_7d_amount: number;
  strategic_item_count: number;
};

type ApiData = {
  group_by: 'contract' | 'supplier' | 'payment_date' | string;
  summary: Summary;
  groups: GroupRow[];
  rows: DetailRow[];
};

const apiBase = (import.meta.env.VITE_API_BASE ?? '').replace(/\/$/, '');

const loading = ref(false);
const errorText = ref('');
const groupBy = ref<'contract' | 'supplier' | 'payment_date'>('contract');
const keyword = ref('');
const contractLifecycle = ref('');
const itemLifecycle = ref('');
const payStart = ref('');
const payEnd = ref('');
const includeClosed = ref(false);
const selectedGroupKey = ref('');

const summary = ref<Summary>({
  contract_count: 0,
  supplier_count: 0,
  item_count: 0,
  total_payable_amount: 0,
  pending_amount: 0,
  overdue_amount: 0,
  paid_amount: 0,
  due_7d_amount: 0,
  strategic_item_count: 0,
});
const groups = ref<GroupRow[]>([]);
const rows = ref<DetailRow[]>([]);

const groupedRows = computed(() => {
  const key = String(selectedGroupKey.value || '');
  if (!key) return rows.value;
  return rows.value.filter((x) => String(x.group_key || '') === key);
});

const money = (v: number): string => {
  const n = Number(v || 0);
  return `¥${n.toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`;
};

const lifecycleText = (v: string): string => {
  const key = String(v || '').toLowerCase();
  if (key === 'active') return '执行中';
  if (key === 'paused') return '暂停';
  if (key === 'ended') return '已结束';
  if (key === 'received') return '已支付';
  if (key === 'overdue') return '已逾期';
  return '待支付';
};

const dueText = (days: number): string => {
  const d = Number(days || 0);
  if (d < 0) return `已逾期 ${Math.abs(d)} 天`;
  if (d === 0) return '今日到期';
  return `${d} 天后到期`;
};

const fetchDynamic = async (): Promise<void> => {
  loading.value = true;
  errorText.value = '';
  try {
    const q = new URLSearchParams();
    q.set('group_by', groupBy.value);
    if (keyword.value.trim()) q.set('keyword', keyword.value.trim());
    if (contractLifecycle.value) q.set('contract_lifecycle', contractLifecycle.value);
    if (itemLifecycle.value) q.set('item_lifecycle', itemLifecycle.value);
    if (payStart.value) q.set('pay_start', payStart.value);
    if (payEnd.value) q.set('pay_end', payEnd.value);
    q.set('include_closed', includeClosed.value ? 'true' : 'false');

    const res = await fetch(`${apiBase}/api/v1/contracts/payable/dynamic?${q.toString()}`, {
      credentials: 'include'
    });
    const payload = await res.json().catch(() => ({}));
    if (!res.ok || payload?.code !== 0) {
      throw new Error(String(payload?.message || payload?.detail || `请求失败(${res.status})`));
    }

    const data = (payload?.data || {}) as ApiData;
    summary.value = {
      contract_count: Number(data?.summary?.contract_count || 0),
      supplier_count: Number(data?.summary?.supplier_count || 0),
      item_count: Number(data?.summary?.item_count || 0),
      total_payable_amount: Number(data?.summary?.total_payable_amount || 0),
      pending_amount: Number(data?.summary?.pending_amount || 0),
      overdue_amount: Number(data?.summary?.overdue_amount || 0),
      paid_amount: Number(data?.summary?.paid_amount || 0),
      due_7d_amount: Number(data?.summary?.due_7d_amount || 0),
      strategic_item_count: Number(data?.summary?.strategic_item_count || 0),
    };
    groups.value = Array.isArray(data?.groups) ? data.groups : [];
    rows.value = Array.isArray(data?.rows) ? data.rows : [];

    const inList = groups.value.some((x) => String(x.group_key || '') === String(selectedGroupKey.value || ''));
    if (!inList) {
      selectedGroupKey.value = String(groups.value[0]?.group_key || '');
    }
  } catch (err) {
    errorText.value = err instanceof Error ? err.message : '应付动态管理加载失败';
    groups.value = [];
    rows.value = [];
  } finally {
    loading.value = false;
  }
};

const clearFilters = (): void => {
  keyword.value = '';
  contractLifecycle.value = '';
  itemLifecycle.value = '';
  payStart.value = '';
  payEnd.value = '';
  includeClosed.value = false;
  groupBy.value = 'contract';
  fetchDynamic();
};

onMounted(() => {
  fetchDynamic();
});
</script>

<template>
  <section class="pdm-panel">
    <header class="pdm-head">
      <div>
        <p class="eyebrow">应付款管理</p>
        <h4>应付款动态管理</h4>
      </div>
      <div class="pdm-actions">
        <button type="button" class="pdm-btn" @click="clearFilters">重置</button>
        <button type="button" class="pdm-btn primary" :disabled="loading" @click="fetchDynamic">查询</button>
      </div>
    </header>

    <section class="pdm-filters">
      <label>
        关键词
        <input v-model.trim="keyword" type="text" placeholder="合同/供应商/项目/条款说明" @keydown.enter="fetchDynamic" />
      </label>
      <label>
        分类维度
        <select v-model="groupBy">
          <option value="contract">按合同</option>
          <option value="supplier">按供应商</option>
          <option value="payment_date">按付款日</option>
        </select>
      </label>
      <label>
        合同生命周期
        <select v-model="contractLifecycle">
          <option value="">全部</option>
          <option value="active">执行中</option>
          <option value="paused">暂停</option>
          <option value="ended">已结束</option>
        </select>
      </label>
      <label>
        款项生命周期
        <select v-model="itemLifecycle">
          <option value="">全部</option>
          <option value="pending">待支付</option>
          <option value="overdue">已逾期</option>
          <option value="received">已支付</option>
        </select>
      </label>
      <label>
        付款日起
        <input v-model="payStart" type="date" />
      </label>
      <label>
        付款日止
        <input v-model="payEnd" type="date" />
      </label>
      <label class="pdm-check">
        <input v-model="includeClosed" type="checkbox" />
        包含已结束合同
      </label>
    </section>

    <section class="pdm-kpis">
      <article class="pdm-kpi"><span>应付合同</span><strong>{{ summary.contract_count }}</strong></article>
      <article class="pdm-kpi"><span>供应商数</span><strong>{{ summary.supplier_count }}</strong></article>
      <article class="pdm-kpi"><span>款项条数</span><strong>{{ summary.item_count }}</strong></article>
      <article class="pdm-kpi"><span>应付总额</span><strong>{{ money(summary.total_payable_amount) }}</strong></article>
      <article class="pdm-kpi"><span>待支付</span><strong>{{ money(summary.pending_amount) }}</strong></article>
      <article class="pdm-kpi"><span>逾期待付</span><strong class="warn">{{ money(summary.overdue_amount) }}</strong></article>
      <article class="pdm-kpi"><span>已支付</span><strong>{{ money(summary.paid_amount) }}</strong></article>
      <article class="pdm-kpi"><span>7天内到期</span><strong>{{ money(summary.due_7d_amount) }}</strong></article>
      <article class="pdm-kpi"><span>战略保障条目</span><strong>{{ summary.strategic_item_count }}</strong></article>
    </section>

    <section class="pdm-main">
      <article class="pdm-card pdm-left">
        <div class="pdm-card-head">
          <h5>分类结果</h5>
          <span>{{ groups.length }} 组</span>
        </div>
        <div class="pdm-list">
          <div v-if="!groups.length" class="pdm-empty">暂无分类结果</div>
          <button
            v-for="g in groups"
            :key="g.group_key"
            type="button"
            class="pdm-group-item"
            :class="{ active: g.group_key === selectedGroupKey }"
            @click="selectedGroupKey = g.group_key"
          >
            <div class="title">{{ g.group_label }}</div>
            <div class="sub">条数 {{ g.item_count }} · 合同 {{ g.contract_count }} · 供应商 {{ g.supplier_count }}</div>
            <div class="sub">待支付 {{ money(g.pending_amount) }} · 逾期 {{ money(g.overdue_amount) }}</div>
          </button>
        </div>
      </article>

      <article class="pdm-card pdm-right">
        <div class="pdm-card-head">
          <h5>应付款条款明细（含付款时间计算）</h5>
          <span>{{ groupedRows.length }} 条</span>
        </div>
        <div class="pdm-table-wrap">
          <table class="pdm-table">
            <thead>
              <tr>
                <th>合同</th>
                <th>供应商</th>
                <th>条款说明</th>
                <th>金额</th>
                <th>付款日</th>
                <th>优先级</th>
                <th>战略保障</th>
                <th>状态</th>
              </tr>
            </thead>
            <tbody>
              <tr v-if="!groupedRows.length">
                <td colspan="8" class="pdm-empty-cell">暂无明细</td>
              </tr>
              <tr v-for="row in groupedRows" :key="row.bill_id">
                <td>{{ row.contract_title || `合同-${row.contract_id}` }}</td>
                <td>{{ row.supplier_name || '-' }}</td>
                <td :title="row.priority_reason || ''">{{ row.remark || '-' }}</td>
                <td>{{ money(row.amount) }}</td>
                <td>
                  {{ row.pay_date || '未设置' }}
                  <div class="sub">{{ dueText(row.days_to_pay) }}</div>
                </td>
                <td><span class="state" :class="row.priority.toLowerCase()">{{ row.priority }}</span></td>
                <td>{{ row.strategic_supplier ? '是' : '否' }}</td>
                <td>
                  <span class="state" :class="row.item_lifecycle">{{ lifecycleText(row.item_lifecycle) }}</span>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </article>
    </section>

    <div v-if="loading" class="pdm-state">正在加载应付动态管理数据...</div>
    <div v-if="errorText" class="pdm-state err">{{ errorText }}</div>
  </section>
</template>

<style scoped>
.pdm-panel {
  margin-top: 12px;
  border: 1px solid #c9cdd4;
  border-radius: 4px;
  background: #ffffff;
  padding: 12px;
  display: grid;
  gap: 10px;
}

.pdm-head {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 8px;
}

.pdm-head h4 {
  margin: 4px 0 0;
  color: #1d2129;
}

.pdm-actions {
  display: inline-flex;
  gap: 8px;
}

.pdm-btn {
  height: 30px;
  border: 1px solid #c9cdd4;
  border-radius: 4px;
  background: #f7f8fa;
  color: #1d2129;
  font-size: 0.76rem;
  padding: 0 10px;
  cursor: pointer;
}

.pdm-btn.primary {
  border-color: #165dff;
  background: #165dff;
  color: #fff;
}

.pdm-filters {
  display: grid;
  grid-template-columns: repeat(7, minmax(0, 1fr));
  gap: 8px;
}

.pdm-filters label {
  display: grid;
  gap: 5px;
  color: #1d2129;
  font-size: 0.74rem;
  min-width: 0;
}

.pdm-filters input,
.pdm-filters select {
  height: 30px;
  border: 1px solid #c9cdd4;
  border-radius: 4px;
  background: #fff;
  color: #1d2129;
  padding: 0 8px;
}

.pdm-check {
  align-self: end;
  display: inline-flex !important;
  align-items: center;
  gap: 6px;
}

.pdm-check input {
  width: 14px;
  height: 14px;
}

.pdm-kpis {
  display: grid;
  grid-template-columns: repeat(9, minmax(0, 1fr));
  gap: 8px;
}

.pdm-kpi {
  border: 1px solid #c9cdd4;
  border-radius: 4px;
  background: #f7f8fa;
  padding: 8px;
}

.pdm-kpi span {
  color: #4e5969;
  font-size: 0.72rem;
}

.pdm-kpi strong {
  display: block;
  margin-top: 4px;
  color: #165dff;
  font-size: 0.88rem;
}

.pdm-kpi strong.warn {
  color: #165dff;
}

.pdm-main {
  display: grid;
  grid-template-columns: 34% 66%;
  gap: 10px;
}

.pdm-card {
  border: 1px solid #c9cdd4;
  border-radius: 4px;
  background: #fff;
  padding: 10px;
  min-height: 0;
}

.pdm-left,
.pdm-right {
  height: 520px;
  display: flex;
  flex-direction: column;
}

.pdm-card-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 8px;
  color: #1d2129;
  font-size: 0.75rem;
}

.pdm-card-head h5 {
  margin: 0;
  color: #1d2129;
  font-size: 0.9rem;
}

.pdm-list {
  flex: 1;
  min-height: 0;
  overflow: auto;
  display: grid;
  gap: 6px;
}

.pdm-group-item {
  border: 1px solid #e5e6eb;
  border-radius: 4px;
  background: #ffffff;
  text-align: left;
  cursor: pointer;
  padding: 8px;
}

.pdm-group-item.active {
  border-color: #165dff;
  background: #e8f3ff;
}

.pdm-group-item .title {
  font-size: 0.8rem;
  font-weight: 700;
  color: #1d2129;
}

.pdm-group-item .sub {
  margin-top: 3px;
  font-size: 0.72rem;
  color: #4e5969;
}

.pdm-table-wrap {
  flex: 1;
  min-height: 0;
  overflow: auto;
}

.pdm-table {
  width: 100%;
  border-collapse: collapse;
  font-size: 0.76rem;
}

.pdm-table th,
.pdm-table td {
  border-bottom: 1px solid #e5e6eb;
  text-align: left;
  padding: 7px 8px;
  vertical-align: top;
}

.pdm-table th {
  position: sticky;
  top: 0;
  background: #f7f8fa;
  color: #4e5969;
}

.state {
  font-size: 0.72rem;
  border-radius: 999px;
  padding: 2px 7px;
  border: 1px solid transparent;
}

.state.pending,
.state.p2,
.state.p3 {
  color: #1d2129;
  border-color: #c9cdd4;
  background: #f7f8fa;
}

.state.overdue,
.state.p0,
.state.p1 {
  color: #165dff;
  border-color: #bedaff;
  background: #e8f3ff;
}

.state.received {
  color: #2f7d55;
  border-color: #b9e0ce;
  background: #edf9f2;
}

.sub {
  margin-top: 3px;
  color: #4e5969;
  font-size: 0.72rem;
}

.pdm-empty,
.pdm-empty-cell {
  color: #4e5969;
  text-align: center;
}

.pdm-state {
  font-size: 0.76rem;
  color: #1d2129;
}

.pdm-state.err {
  color: #165dff;
}

@media (max-width: 1280px) {
  .pdm-filters {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .pdm-kpis {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }

  .pdm-main {
    grid-template-columns: 1fr;
  }
}
</style>
