<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';

type AlertSummary = {
  alert_count: number;
  high_count: number;
  medium_count: number;
  low_count: number;
  pending_total: number;
  overdue_total: number;
  due_soon_total: number;
};

type AlertRow = {
  contract_id: number;
  contract_title: string;
  project_name: string;
  customer_name: string;
  bill_id: number;
  amount: number;
  remark: string;
  due_date?: string | null;
  days_to_due: number;
  overdue_days: number;
  contract_lifecycle: string;
  item_lifecycle: string;
  alert_level: 'high' | 'medium' | 'low' | string;
  alert_stage: string;
};

const apiBase = (import.meta.env.VITE_API_BASE ?? '').replace(/\/$/, '');

const loading = ref(false);
const errorText = ref('');
const remindDays = ref(7);
const keyword = ref('');
const includeClosed = ref(false);
const levelFilter = ref('');
const rows = ref<AlertRow[]>([]);
const summary = ref<AlertSummary>({
  alert_count: 0,
  high_count: 0,
  medium_count: 0,
  low_count: 0,
  pending_total: 0,
  overdue_total: 0,
  due_soon_total: 0,
});

const filteredRows = computed(() => {
  const lv = String(levelFilter.value || '').trim();
  if (!lv) return rows.value;
  return rows.value.filter((x) => String(x.alert_level || '') === lv);
});

const money = (v: number): string => {
  const n = Number(v || 0);
  return `¥${n.toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`;
};

const dueText = (days: number): string => {
  const d = Number(days || 0);
  if (d < 0) return `已逾期 ${Math.abs(d)} 天`;
  if (d === 0) return '今日到期';
  return `${d} 天后到期`;
};

const fetchAlerts = async (): Promise<void> => {
  loading.value = true;
  errorText.value = '';
  try {
    const q = new URLSearchParams();
    q.set('remind_days', String(Number(remindDays.value || 7)));
    q.set('include_closed', includeClosed.value ? 'true' : 'false');
    if (keyword.value.trim()) q.set('keyword', keyword.value.trim());

    const res = await fetch(`${apiBase}/api/v1/contracts/receivable/alerts?${q.toString()}`, {
      credentials: 'include',
    });
    const payload = await res.json().catch(() => ({}));
    if (!res.ok || payload?.code !== 0) {
      throw new Error(String(payload?.message || payload?.detail || `请求失败(${res.status})`));
    }
    const data = payload?.data || {};
    summary.value = {
      alert_count: Number(data?.summary?.alert_count || 0),
      high_count: Number(data?.summary?.high_count || 0),
      medium_count: Number(data?.summary?.medium_count || 0),
      low_count: Number(data?.summary?.low_count || 0),
      pending_total: Number(data?.summary?.pending_total || 0),
      overdue_total: Number(data?.summary?.overdue_total || 0),
      due_soon_total: Number(data?.summary?.due_soon_total || 0),
    };
    rows.value = Array.isArray(data?.rows) ? data.rows : [];
  } catch (err) {
    errorText.value = err instanceof Error ? err.message : '应收未收预警加载失败';
    rows.value = [];
  } finally {
    loading.value = false;
  }
};

onMounted(() => {
  fetchAlerts();
});
</script>

<template>
  <section class="rua-panel">
    <header class="rua-head">
      <div>
        <p class="eyebrow">应收款管理</p>
        <h4>应收未收预警</h4>
      </div>
      <div class="rua-actions">
        <label>
          提前提醒天数
          <input v-model.number="remindDays" type="number" min="1" max="60" />
        </label>
        <button type="button" class="rua-btn primary" :disabled="loading" @click="fetchAlerts">查询预警</button>
      </div>
    </header>

    <section class="rua-filters">
      <label>
        关键词
        <input v-model.trim="keyword" type="text" placeholder="合同/客户/款项说明" @keydown.enter="fetchAlerts" />
      </label>
      <label>
        风险等级
        <select v-model="levelFilter">
          <option value="">全部</option>
          <option value="high">高</option>
          <option value="medium">中</option>
          <option value="low">低</option>
        </select>
      </label>
      <label class="rua-check">
        <input v-model="includeClosed" type="checkbox" />
        包含已结束合同
      </label>
    </section>

    <section class="rua-kpis">
      <article class="rua-kpi"><span>预警总数</span><strong>{{ summary.alert_count }}</strong></article>
      <article class="rua-kpi"><span>高风险</span><strong class="high">{{ summary.high_count }}</strong></article>
      <article class="rua-kpi"><span>中风险</span><strong class="medium">{{ summary.medium_count }}</strong></article>
      <article class="rua-kpi"><span>低风险</span><strong>{{ summary.low_count }}</strong></article>
      <article class="rua-kpi"><span>待回款总额</span><strong>{{ money(summary.pending_total) }}</strong></article>
      <article class="rua-kpi"><span>逾期总额</span><strong class="high">{{ money(summary.overdue_total) }}</strong></article>
      <article class="rua-kpi"><span>到期提醒金额</span><strong>{{ money(summary.due_soon_total) }}</strong></article>
    </section>

    <section class="rua-table-card">
      <div class="rua-table-wrap">
        <table class="rua-table">
          <thead>
            <tr>
              <th>合同</th>
              <th>客户</th>
              <th>款项说明</th>
              <th>金额</th>
              <th>到期信息</th>
              <th>风险等级</th>
              <th>催收阶段</th>
            </tr>
          </thead>
          <tbody>
            <tr v-if="!filteredRows.length">
              <td colspan="7" class="empty">暂无预警数据</td>
            </tr>
            <tr v-for="row in filteredRows" :key="row.bill_id">
              <td>{{ row.contract_title || `合同-${row.contract_id}` }}</td>
              <td>{{ row.customer_name || '-' }}</td>
              <td>{{ row.remark || '-' }}</td>
              <td>{{ money(row.amount) }}</td>
              <td>
                {{ row.due_date || '未设置' }}
                <div class="sub">{{ dueText(row.days_to_due) }}</div>
              </td>
              <td>
                <span class="badge" :class="row.alert_level">{{ row.alert_level === 'high' ? '高' : row.alert_level === 'medium' ? '中' : '低' }}</span>
              </td>
              <td>{{ row.alert_stage || '-' }}</td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>

    <div v-if="loading" class="rua-state">正在加载应收未收预警...</div>
    <div v-if="errorText" class="rua-state err">{{ errorText }}</div>
  </section>
</template>

<style scoped>
.rua-panel {
  margin-top: 12px;
  border: 1px solid #c9cdd4;
  border-radius: 4px;
  background: #fff;
  padding: 12px;
  display: grid;
  gap: 10px;
}

.rua-head {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 10px;
}

.rua-head h4 {
  margin: 4px 0 0;
  color: #1d2129;
}

.rua-actions {
  display: inline-flex;
  align-items: end;
  gap: 8px;
}

.rua-actions label {
  display: grid;
  gap: 4px;
  font-size: 0.74rem;
  color: #1d2129;
}

.rua-actions input,
.rua-filters input,
.rua-filters select {
  height: 30px;
  border: 1px solid #c9cdd4;
  border-radius: 4px;
  background: #fff;
  color: #1d2129;
  padding: 0 8px;
}

.rua-btn {
  height: 30px;
  border: 1px solid #c9cdd4;
  border-radius: 4px;
  background: #f7f8fa;
  color: #1d2129;
  font-size: 0.76rem;
  padding: 0 10px;
  cursor: pointer;
}

.rua-btn.primary {
  border-color: #165dff;
  background: #165dff;
  color: #fff;
}

.rua-filters {
  display: grid;
  grid-template-columns: 2fr 1fr auto;
  gap: 8px;
}

.rua-filters label {
  display: grid;
  gap: 5px;
  font-size: 0.74rem;
  color: #1d2129;
}

.rua-check {
  display: inline-flex !important;
  align-items: center;
  gap: 6px;
  align-self: end;
}

.rua-kpis {
  display: grid;
  grid-template-columns: repeat(7, minmax(0, 1fr));
  gap: 8px;
}

.rua-kpi {
  border: 1px solid #c9cdd4;
  border-radius: 4px;
  background: #f7f8fa;
  padding: 8px;
}

.rua-kpi span {
  color: #4e5969;
  font-size: 0.72rem;
}

.rua-kpi strong {
  display: block;
  margin-top: 4px;
  color: #165dff;
  font-size: 0.88rem;
}

.rua-kpi strong.high {
  color: #165dff;
}

.rua-kpi strong.medium {
  color: #9a671f;
}

.rua-table-card {
  border: 1px solid #c9cdd4;
  border-radius: 4px;
  background: #fff;
  padding: 10px;
}

.rua-table-wrap {
  max-height: 520px;
  overflow: auto;
}

.rua-table {
  width: 100%;
  border-collapse: collapse;
  font-size: 0.76rem;
}

.rua-table th,
.rua-table td {
  border-bottom: 1px solid #e5e6eb;
  text-align: left;
  padding: 7px 8px;
  vertical-align: top;
}

.rua-table th {
  position: sticky;
  top: 0;
  background: #f7f8fa;
  color: #4e5969;
}

.badge {
  font-size: 0.72rem;
  border-radius: 999px;
  padding: 2px 7px;
  border: 1px solid transparent;
}

.badge.high {
  color: #165dff;
  border-color: #bedaff;
  background: #e8f3ff;
}

.badge.medium {
  color: #9a671f;
  border-color: #e3c598;
  background: #f7f8fa;
}

.badge.low {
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

.rua-state {
  font-size: 0.76rem;
  color: #1d2129;
}

.rua-state.err {
  color: #165dff;
}

@media (max-width: 1280px) {
  .rua-filters {
    grid-template-columns: 1fr;
  }

  .rua-kpis {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
}
</style>
