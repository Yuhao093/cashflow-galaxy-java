<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';

type PlanRow = {
  contract_id: number;
  contract_title: string;
  supplier_name: string;
  total_amount: number;
  paid_amount: number;
  remaining_amount: number;
  planned_pay_date?: string | null;
  days_to_pay: number;
  reminder_date?: string | null;
  status: string;
  remark: string;
  strategic_supplier: boolean;
};

type PlanSummary = {
  total_items: number;
  payable_total: number;
  paid_total: number;
  remaining_total: number;
  due_soon_count: number;
  overdue_count: number;
  within_horizon_amount: number;
  available_funds: number;
  gap_within_horizon: number;
  utilization_ratio: number;
};

const apiBase = (import.meta.env.VITE_API_BASE ?? '').replace(/\/$/, '');

const loading = ref(false);
const errorText = ref('');
const horizonDays = ref(30);
const remindDays = ref(7);
const availableFunds = ref(0);
const rows = ref<PlanRow[]>([]);
const summary = ref<PlanSummary>({
  total_items: 0,
  payable_total: 0,
  paid_total: 0,
  remaining_total: 0,
  due_soon_count: 0,
  overdue_count: 0,
  within_horizon_amount: 0,
  available_funds: 0,
  gap_within_horizon: 0,
  utilization_ratio: 0,
});

const hasGap = computed(() => summary.value.gap_within_horizon > 0.01);

const money = (v: number): string => {
  const n = Number(v || 0);
  return `¥${n.toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`;
};

const percent = (v: number): string => `${(Number(v || 0) * 100).toFixed(1)}%`;

const dueTag = (days: number): string => {
  const d = Number(days || 0);
  if (d < 0) return `逾期${Math.abs(d)}天`;
  if (d === 0) return '今日到期';
  return `${d}天后到期`;
};

const statusClass = (status: string): string => {
  const s = String(status || '').toLowerCase();
  if (s.includes('overdue') || s.includes('逾期')) return 'danger';
  if (s.includes('due_soon') || s.includes('临期') || s.includes('soon')) return 'warn';
  if (s.includes('paid') || s.includes('已付')) return 'ok';
  return 'normal';
};

const fetchPlan = async (): Promise<void> => {
  loading.value = true;
  errorText.value = '';
  try {
    const q = new URLSearchParams();
    q.set('horizon_days', String(Number(horizonDays.value || 30)));
    q.set('remind_days', String(Number(remindDays.value || 7)));
    q.set('available_funds', String(Number(availableFunds.value || 0)));

    const res = await fetch(`${apiBase}/api/v1/contracts/payable/plan?${q.toString()}`, {
      credentials: 'include',
    });
    const payload = await res.json().catch(() => ({}));
    if (!res.ok || payload?.code !== 0) {
      throw new Error(String(payload?.message || payload?.detail || `请求失败(${res.status})`));
    }

    const data = payload?.data || {};
    const sm = data?.summary || {};
    summary.value = {
      total_items: Number(sm.total_items || 0),
      payable_total: Number(sm.payable_total || 0),
      paid_total: Number(sm.paid_total || 0),
      remaining_total: Number(sm.remaining_total || 0),
      due_soon_count: Number(sm.due_soon_count || 0),
      overdue_count: Number(sm.overdue_count || 0),
      within_horizon_amount: Number(sm.within_horizon_amount || 0),
      available_funds: Number(sm.available_funds || 0),
      gap_within_horizon: Number(sm.gap_within_horizon || 0),
      utilization_ratio: Number(sm.utilization_ratio || 0),
    };
    rows.value = Array.isArray(data?.rows) ? data.rows : [];
  } catch (err) {
    errorText.value = err instanceof Error ? err.message : '应付计划加载失败';
    rows.value = [];
  } finally {
    loading.value = false;
  }
};

onMounted(() => {
  fetchPlan();
});
</script>

<template>
  <section class="ppm-panel">
    <header class="ppm-head">
      <div>
        <p class="eyebrow">应付款管理</p>
        <h4>应付计划管理</h4>
      </div>
      <div class="ppm-tools">
        <label>
          预测窗口
          <input v-model.number="horizonDays" type="number" min="7" max="180" />
        </label>
        <label>
          提醒阈值
          <input v-model.number="remindDays" type="number" min="1" max="60" />
        </label>
        <label>
          可用资金
          <input v-model.number="availableFunds" type="number" min="0" step="1000" />
        </label>
        <button type="button" class="ppm-btn" :disabled="loading" @click="fetchPlan">更新计划</button>
      </div>
    </header>

    <section class="ppm-kpis">
      <article class="ppm-kpi"><span>应付条目</span><strong>{{ summary.total_items }}</strong></article>
      <article class="ppm-kpi"><span>应付总额</span><strong>{{ money(summary.payable_total) }}</strong></article>
      <article class="ppm-kpi"><span>已付总额</span><strong>{{ money(summary.paid_total) }}</strong></article>
      <article class="ppm-kpi"><span>未付余额</span><strong>{{ money(summary.remaining_total) }}</strong></article>
      <article class="ppm-kpi"><span>窗口内到期</span><strong>{{ money(summary.within_horizon_amount) }}</strong></article>
      <article class="ppm-kpi"><span>可用资金匹配率</span><strong>{{ percent(summary.utilization_ratio) }}</strong></article>
      <article class="ppm-kpi"><span>临期笔数</span><strong>{{ summary.due_soon_count }}</strong></article>
      <article class="ppm-kpi"><span>逾期笔数</span><strong>{{ summary.overdue_count }}</strong></article>
    </section>

    <section class="ppm-alert" :class="hasGap ? 'danger' : 'ok'">
      <template v-if="hasGap">
        资金匹配分析：窗口期内应付金额 {{ money(summary.within_horizon_amount) }}，可用资金 {{ money(summary.available_funds) }}，预计缺口 {{ money(summary.gap_within_horizon) }}。
      </template>
      <template v-else>
        资金匹配分析：当前窗口期资金可覆盖预计应付计划。
      </template>
    </section>

    <section class="ppm-table-card">
      <div class="ppm-table-wrap">
        <table class="ppm-table">
          <thead>
            <tr>
              <th>合同/供应商</th>
              <th>应付金额</th>
              <th>已付金额</th>
              <th>未付余额</th>
              <th>计划付款日</th>
              <th>到期状态</th>
              <th>提醒日</th>
              <th>备注</th>
            </tr>
          </thead>
          <tbody>
            <tr v-if="!rows.length">
              <td colspan="8" class="empty">暂无应付计划数据</td>
            </tr>
            <tr v-for="row in rows" :key="`${row.contract_id}-${row.planned_pay_date || ''}`">
              <td>
                <div>{{ row.contract_title || `合同-${row.contract_id}` }}</div>
                <div class="sub">{{ row.supplier_name || '-' }}<span v-if="row.strategic_supplier"> · 战略保障</span></div>
              </td>
              <td>{{ money(row.total_amount) }}</td>
              <td>{{ money(row.paid_amount) }}</td>
              <td>{{ money(row.remaining_amount) }}</td>
              <td>{{ row.planned_pay_date || '未设置' }}</td>
              <td><span class="status" :class="statusClass(row.status)">{{ dueTag(row.days_to_pay) }}</span></td>
              <td>{{ row.reminder_date || '-' }}</td>
              <td :title="row.remark || ''">{{ row.remark || '-' }}</td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>

    <div v-if="loading" class="ppm-state">正在计算应付计划预测...</div>
    <div v-if="errorText" class="ppm-state err">{{ errorText }}</div>
  </section>
</template>

<style scoped>
.ppm-panel {
  margin-top: 12px;
  border: 1px solid #c9cdd4;
  border-radius: 4px;
  background: #fff;
  padding: 12px;
  display: grid;
  gap: 10px;
}

.ppm-head {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 8px;
}

.ppm-head h4 {
  margin: 4px 0 0;
  color: #1d2129;
}

.ppm-tools {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 8px;
  align-items: end;
}

.ppm-tools label {
  display: grid;
  gap: 4px;
  color: #1d2129;
  font-size: 0.74rem;
}

.ppm-tools input {
  border: 1px solid #c9cdd4;
  border-radius: 4px;
  background: #fff;
  color: #1d2129;
  padding: 6px 8px;
}

.ppm-btn {
  height: 30px;
  border: 1px solid #165dff;
  border-radius: 4px;
  background: #165dff;
  color: #fff;
  font-size: 0.76rem;
  padding: 0 10px;
  cursor: pointer;
}

.ppm-kpis {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 8px;
}

.ppm-kpi {
  border: 1px solid #c9cdd4;
  border-radius: 4px;
  background: #f7f8fa;
  padding: 8px;
}

.ppm-kpi span {
  color: #4e5969;
  font-size: 0.72rem;
}

.ppm-kpi strong {
  display: block;
  margin-top: 4px;
  color: #165dff;
  font-size: 0.88rem;
}

.ppm-alert {
  border: 1px solid #c9cdd4;
  border-radius: 4px;
  background: #f7f8fa;
  padding: 9px 10px;
  color: #1d2129;
  font-size: 0.76rem;
}

.ppm-alert.danger {
  border-color: #bedaff;
  background: #fdf1f2;
  color: #165dff;
}

.ppm-alert.ok {
  border-color: #cce3d5;
  background: #f1faf5;
  color: #357455;
}

.ppm-table-card {
  border: 1px solid #c9cdd4;
  border-radius: 4px;
  background: #fff;
  padding: 10px;
}

.ppm-table-wrap {
  max-height: 500px;
  overflow: auto;
}

.ppm-table {
  width: 100%;
  border-collapse: collapse;
  font-size: 0.76rem;
}

.ppm-table th,
.ppm-table td {
  border-bottom: 1px solid #e5e6eb;
  text-align: left;
  padding: 7px 8px;
  vertical-align: top;
}

.ppm-table th {
  position: sticky;
  top: 0;
  background: #f7f8fa;
  color: #4e5969;
}

.status {
  display: inline-block;
  font-size: 0.72rem;
  border: 1px solid transparent;
  border-radius: 999px;
  padding: 2px 7px;
}

.status.danger {
  color: #165dff;
  border-color: #bedaff;
  background: #fdf1f2;
}

.status.warn {
  color: #1d2129;
  border-color: #c9cdd4;
  background: #f7f8fa;
}

.status.ok {
  color: #2f7d55;
  border-color: #cce3d5;
  background: #f1faf5;
}

.status.normal {
  color: #1d2129;
  border-color: #c9cdd4;
  background: #f7f8fa;
}

.sub {
  margin-top: 3px;
  color: #4e5969;
  font-size: 0.72rem;
}

.empty {
  color: #4e5969;
  text-align: center;
}

.ppm-state {
  font-size: 0.76rem;
  color: #1d2129;
}

.ppm-state.err {
  color: #165dff;
}

@media (max-width: 1280px) {
  .ppm-tools {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .ppm-kpis {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
</style>
