<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';

type GroupRow = {
  group_key: string;
  group_label: string;
  item_count: number;
  contract_count: number;
  customer_count: number;
  total_amount: number;
  pending_amount: number;
  overdue_amount: number;
  received_amount: number;
  earliest_due_date?: string | null;
  latest_due_date?: string | null;
};

type DetailRow = {
  contract_id: number;
  contract_title: string;
  project_name: string;
  customer_name: string;
  contract_category: string;
  contract_lifecycle: string;
  bill_id: number;
  amount: number;
  remark: string;
  due_date?: string | null;
  due_bucket: string;
  due_bucket_label: string;
  item_lifecycle: string;
  is_finished: number;
  overdue_days: number;
  group_key: string;
  group_label: string;
};

type Summary = {
  contract_count: number;
  customer_count: number;
  item_count: number;
  total_receivable_amount: number;
  pending_amount: number;
  overdue_amount: number;
  received_amount: number;
  due_7d_amount: number;
};

type ApiData = {
  group_by: 'contract' | 'customer' | 'due_date' | string;
  summary: Summary;
  groups: GroupRow[];
  rows: DetailRow[];
};

const apiBase = (import.meta.env.VITE_API_BASE ?? '').replace(/\/$/, '');

const loading = ref(false);
const errorText = ref('');
const groupBy = ref<'contract' | 'customer' | 'due_date'>('contract');
const keyword = ref('');
const contractLifecycle = ref('');
const itemLifecycle = ref('');
const dueStart = ref('');
const dueEnd = ref('');
const includeClosed = ref(false);
const selectedGroupKey = ref('');

const summary = ref<Summary>({
  contract_count: 0,
  customer_count: 0,
  item_count: 0,
  total_receivable_amount: 0,
  pending_amount: 0,
  overdue_amount: 0,
  received_amount: 0,
  due_7d_amount: 0,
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
  if (key === 'received') return '已回款';
  if (key === 'overdue') return '已逾期';
  return '待回款';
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
    if (dueStart.value) q.set('due_start', dueStart.value);
    if (dueEnd.value) q.set('due_end', dueEnd.value);
    q.set('include_closed', includeClosed.value ? 'true' : 'false');

    const res = await fetch(`${apiBase}/api/v1/contracts/receivable/dynamic?${q.toString()}`, {
      credentials: 'include'
    });
    const payload = await res.json().catch(() => ({}));
    if (!res.ok || payload?.code !== 0) {
      throw new Error(String(payload?.message || payload?.detail || `请求失败(${res.status})`));
    }

    const data = (payload?.data || {}) as ApiData;
    summary.value = {
      contract_count: Number(data?.summary?.contract_count || 0),
      customer_count: Number(data?.summary?.customer_count || 0),
      item_count: Number(data?.summary?.item_count || 0),
      total_receivable_amount: Number(data?.summary?.total_receivable_amount || 0),
      pending_amount: Number(data?.summary?.pending_amount || 0),
      overdue_amount: Number(data?.summary?.overdue_amount || 0),
      received_amount: Number(data?.summary?.received_amount || 0),
      due_7d_amount: Number(data?.summary?.due_7d_amount || 0),
    };
    groups.value = Array.isArray(data?.groups) ? data.groups : [];
    rows.value = Array.isArray(data?.rows) ? data.rows : [];

    const inList = groups.value.some((x) => String(x.group_key || '') === String(selectedGroupKey.value || ''));
    if (!inList) {
      selectedGroupKey.value = String(groups.value[0]?.group_key || '');
    }
  } catch (err) {
    errorText.value = err instanceof Error ? err.message : '应收动态管理加载失败';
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
  dueStart.value = '';
  dueEnd.value = '';
  includeClosed.value = false;
  groupBy.value = 'contract';
  fetchDynamic();
};

onMounted(() => {
  fetchDynamic();
});
</script>

<template>
  <section class="rdm-panel">
    <header class="rdm-head">
      <div>
        <p class="eyebrow">应收款管理</p>
        <h4>应收动态管理</h4>
      </div>
      <div class="rdm-actions">
        <button type="button" class="rdm-btn" @click="clearFilters">重置</button>
        <button type="button" class="rdm-btn primary" :disabled="loading" @click="fetchDynamic">查询</button>
      </div>
    </header>

    <section class="rdm-filters">
      <label>
        关键词
        <input v-model.trim="keyword" type="text" placeholder="合同/客户/项目/款项说明" @keydown.enter="fetchDynamic" />
      </label>
      <label>
        分类维度
        <select v-model="groupBy">
          <option value="contract">按合同</option>
          <option value="customer">按客户</option>
          <option value="due_date">按到期日</option>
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
          <option value="pending">待回款</option>
          <option value="overdue">已逾期</option>
          <option value="received">已回款</option>
        </select>
      </label>
      <label>
        到期起
        <input v-model="dueStart" type="date" />
      </label>
      <label>
        到期止
        <input v-model="dueEnd" type="date" />
      </label>
      <label class="rdm-check">
        <input v-model="includeClosed" type="checkbox" />
        包含已结束合同
      </label>
    </section>

    <section class="rdm-kpis">
      <article class="rdm-kpi"><span>应收合同</span><strong>{{ summary.contract_count }}</strong></article>
      <article class="rdm-kpi"><span>客户数</span><strong>{{ summary.customer_count }}</strong></article>
      <article class="rdm-kpi"><span>款项条数</span><strong>{{ summary.item_count }}</strong></article>
      <article class="rdm-kpi"><span>应收总额</span><strong>{{ money(summary.total_receivable_amount) }}</strong></article>
      <article class="rdm-kpi"><span>待回款</span><strong>{{ money(summary.pending_amount) }}</strong></article>
      <article class="rdm-kpi"><span>逾期金额</span><strong class="warn">{{ money(summary.overdue_amount) }}</strong></article>
      <article class="rdm-kpi"><span>已回款</span><strong>{{ money(summary.received_amount) }}</strong></article>
      <article class="rdm-kpi"><span>7天内到期</span><strong>{{ money(summary.due_7d_amount) }}</strong></article>
    </section>

    <section class="rdm-main">
      <article class="rdm-card rdm-left">
        <div class="rdm-card-head">
          <h5>分类结果</h5>
          <span>{{ groups.length }} 组</span>
        </div>
        <div class="rdm-list">
          <div v-if="!groups.length" class="rdm-empty">暂无分类结果</div>
          <button
            v-for="g in groups"
            :key="g.group_key"
            type="button"
            class="rdm-group-item"
            :class="{ active: g.group_key === selectedGroupKey }"
            @click="selectedGroupKey = g.group_key"
          >
            <div class="title">{{ g.group_label }}</div>
            <div class="sub">条数 {{ g.item_count }} · 合同 {{ g.contract_count }} · 客户 {{ g.customer_count }}</div>
            <div class="sub">待回款 {{ money(g.pending_amount) }} · 逾期 {{ money(g.overdue_amount) }}</div>
          </button>
        </div>
      </article>

      <article class="rdm-card rdm-right">
        <div class="rdm-card-head">
          <h5>应收款项条件提取明细</h5>
          <span>{{ groupedRows.length }} 条</span>
        </div>
        <div class="rdm-table-wrap">
          <table class="rdm-table">
            <thead>
              <tr>
                <th>合同</th>
                <th>客户</th>
                <th>款项说明</th>
                <th>金额</th>
                <th>到期日</th>
                <th>合同生命周期</th>
                <th>款项生命周期</th>
              </tr>
            </thead>
            <tbody>
              <tr v-if="!groupedRows.length">
                <td colspan="7" class="rdm-empty-cell">暂无明细</td>
              </tr>
              <tr v-for="row in groupedRows" :key="row.bill_id">
                <td>{{ row.contract_title || `合同-${row.contract_id}` }}</td>
                <td>{{ row.customer_name || '-' }}</td>
                <td>{{ row.remark || '-' }}</td>
                <td>{{ money(row.amount) }}</td>
                <td>{{ row.due_date || '未设置' }}</td>
                <td>{{ lifecycleText(row.contract_lifecycle) }}</td>
                <td>
                  <span class="state" :class="row.item_lifecycle">
                    {{ lifecycleText(row.item_lifecycle) }}
                    <template v-if="row.item_lifecycle === 'overdue' && row.overdue_days > 0">（{{ row.overdue_days }}天）</template>
                  </span>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </article>
    </section>

    <div v-if="loading" class="rdm-state">正在加载应收动态管理数据...</div>
    <div v-if="errorText" class="rdm-state err">{{ errorText }}</div>
  </section>
</template>

<style scoped>
.rdm-panel {
  margin-top: 12px;
  border: 1px solid #c9cdd4;
  border-radius: 4px;
  background: #ffffff;
  padding: 12px;
  display: grid;
  gap: 10px;
}

.rdm-head {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 8px;
}

.rdm-head h4 {
  margin: 4px 0 0;
  color: #1d2129;
}

.rdm-actions {
  display: inline-flex;
  gap: 8px;
}

.rdm-btn {
  height: 30px;
  border: 1px solid #c9cdd4;
  border-radius: 4px;
  background: #f7f8fa;
  color: #1d2129;
  font-size: 0.76rem;
  padding: 0 10px;
  cursor: pointer;
}

.rdm-btn.primary {
  border-color: #165dff;
  background: #165dff;
  color: #fff;
}

.rdm-filters {
  display: grid;
  grid-template-columns: repeat(7, minmax(0, 1fr));
  gap: 8px;
}

.rdm-filters label {
  display: grid;
  gap: 5px;
  color: #1d2129;
  font-size: 0.74rem;
  min-width: 0;
}

.rdm-filters input,
.rdm-filters select {
  height: 30px;
  border: 1px solid #c9cdd4;
  border-radius: 4px;
  background: #fff;
  color: #1d2129;
  padding: 0 8px;
}

.rdm-check {
  align-self: end;
  display: inline-flex !important;
  align-items: center;
  gap: 6px;
}

.rdm-check input {
  width: 14px;
  height: 14px;
}

.rdm-kpis {
  display: grid;
  grid-template-columns: repeat(8, minmax(0, 1fr));
  gap: 8px;
}

.rdm-kpi {
  border: 1px solid #c9cdd4;
  border-radius: 4px;
  background: #f7f8fa;
  padding: 8px;
}

.rdm-kpi span {
  color: #4e5969;
  font-size: 0.72rem;
}

.rdm-kpi strong {
  display: block;
  margin-top: 4px;
  color: #165dff;
  font-size: 0.88rem;
}

.rdm-kpi strong.warn {
  color: #165dff;
}

.rdm-main {
  display: grid;
  grid-template-columns: 34% 66%;
  gap: 10px;
}

.rdm-card {
  border: 1px solid #c9cdd4;
  border-radius: 4px;
  background: #fff;
  padding: 10px;
  min-height: 0;
}

.rdm-left {
  height: 520px;
  display: flex;
  flex-direction: column;
}

.rdm-right {
  height: 520px;
  display: flex;
  flex-direction: column;
}

.rdm-card-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 8px;
  color: #1d2129;
  font-size: 0.75rem;
}

.rdm-card-head h5 {
  margin: 0;
  color: #1d2129;
  font-size: 0.9rem;
}

.rdm-list {
  flex: 1;
  min-height: 0;
  overflow: auto;
  display: grid;
  gap: 6px;
}

.rdm-group-item {
  border: 1px solid #e5e6eb;
  border-radius: 4px;
  background: #ffffff;
  text-align: left;
  cursor: pointer;
  padding: 8px;
}

.rdm-group-item.active {
  border-color: #165dff;
  background: #e8f3ff;
}

.rdm-group-item .title {
  font-size: 0.8rem;
  font-weight: 700;
  color: #1d2129;
}

.rdm-group-item .sub {
  margin-top: 3px;
  font-size: 0.72rem;
  color: #4e5969;
}

.rdm-table-wrap {
  flex: 1;
  min-height: 0;
  overflow: auto;
}

.rdm-table {
  width: 100%;
  border-collapse: collapse;
  font-size: 0.76rem;
}

.rdm-table th,
.rdm-table td {
  border-bottom: 1px solid #e5e6eb;
  text-align: left;
  padding: 7px 8px;
  vertical-align: top;
}

.rdm-table th {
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

.state.pending {
  color: #9a671f;
  border-color: #e3c598;
  background: #f7f8fa;
}

.state.overdue {
  color: #165dff;
  border-color: #bedaff;
  background: #e8f3ff;
}

.state.received {
  color: #1d2129;
  border-color: #c9cdd4;
  background: #f7f8fa;
}

.rdm-empty,
.rdm-empty-cell {
  color: #4e5969;
  font-size: 0.76rem;
  text-align: center;
  border: 1px dashed #c9cdd4;
  border-radius: 4px;
  padding: 16px 8px;
}

.rdm-empty-cell {
  border: 0;
}

.rdm-state {
  font-size: 0.76rem;
  color: #1d2129;
}

.rdm-state.err {
  color: #165dff;
}

@media (max-width: 1280px) {
  .rdm-filters {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }

  .rdm-kpis {
    grid-template-columns: repeat(4, minmax(0, 1fr));
  }

  .rdm-main {
    grid-template-columns: 1fr;
  }

  .rdm-left,
  .rdm-right {
    height: 420px;
  }
}
</style>
