<script setup lang="ts">
import { onMounted, ref } from 'vue';

type Rules = {
  remind_days: number;
  horizon_days: number;
  minimum_reserve_ratio: number;
  strategic_suppliers: string[];
  strategic_keywords: string[];
  hard_protect_keywords: string[];
  overdue_weight: number;
  due_soon_weight: number;
  strategic_weight: number;
  hard_protect_weight: number;
  large_amount_weight: number;
};

type SuggestRow = {
  order_no: number;
  contract_id: number;
  contract_title: string;
  supplier_name: string;
  bill_id: number;
  amount: number;
  planned_pay_date?: string | null;
  days_to_pay: number;
  priority: string;
  priority_score: number;
  priority_reason: string;
  strategic_supplier: boolean;
  recommended_pay_amount: number;
  uncovered_amount: number;
};

type SuggestSummary = {
  horizon_days: number;
  item_count: number;
  available_funds: number;
  payable_total: number;
  allocated_total: number;
  shortage_total: number;
};

const apiBase = (import.meta.env.VITE_API_BASE ?? '').replace(/\/$/, '');

const loading = ref(false);
const saving = ref(false);
const errorText = ref('');
const statusText = ref('');
const availableFunds = ref(0);
const rules = ref<Rules>({
  remind_days: 7,
  horizon_days: 30,
  minimum_reserve_ratio: 0.3,
  strategic_suppliers: [],
  strategic_keywords: [],
  hard_protect_keywords: [],
  overdue_weight: 100,
  due_soon_weight: 70,
  strategic_weight: 70,
  hard_protect_weight: 80,
  large_amount_weight: 40,
});
const strategicSuppliersText = ref('');
const strategicKeywordsText = ref('');
const hardProtectKeywordsText = ref('');
const summary = ref<SuggestSummary>({
  horizon_days: 30,
  item_count: 0,
  available_funds: 0,
  payable_total: 0,
  allocated_total: 0,
  shortage_total: 0,
});
const rows = ref<SuggestRow[]>([]);

const money = (v: number): string => {
  const n = Number(v || 0);
  return `¥${n.toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`;
};

const dueText = (days: number): string => {
  const d = Number(days || 0);
  if (d < 0) return `逾期${Math.abs(d)}天`;
  if (d === 0) return '今日到期';
  return `${d}天后到期`;
};

const parseTextList = (txt: string): string[] => {
  return String(txt || '')
    .split(/[\n,，;；]/)
    .map((x) => x.trim())
    .filter(Boolean)
    .slice(0, 200);
};

const loadConfig = async (): Promise<void> => {
  const res = await fetch(`${apiBase}/api/v1/contracts/payable/priority/config`, { credentials: 'include' });
  const payload = await res.json().catch(() => ({}));
  if (!res.ok || payload?.code !== 0) {
    throw new Error(String(payload?.message || payload?.detail || `请求失败(${res.status})`));
  }
  const data = (payload?.data || {}) as Rules;
  rules.value = {
    ...rules.value,
    ...data,
    strategic_suppliers: Array.isArray(data?.strategic_suppliers) ? data.strategic_suppliers : [],
    strategic_keywords: Array.isArray(data?.strategic_keywords) ? data.strategic_keywords : [],
    hard_protect_keywords: Array.isArray(data?.hard_protect_keywords) ? data.hard_protect_keywords : [],
  };
  strategicSuppliersText.value = rules.value.strategic_suppliers.join('\n');
  strategicKeywordsText.value = rules.value.strategic_keywords.join('，');
  hardProtectKeywordsText.value = rules.value.hard_protect_keywords.join('，');
};

const loadSuggestions = async (): Promise<void> => {
  const q = new URLSearchParams();
  q.set('horizon_days', String(Number(rules.value.horizon_days || 30)));
  q.set('available_funds', String(Number(availableFunds.value || 0)));

  const res = await fetch(`${apiBase}/api/v1/contracts/payable/priority/suggestions?${q.toString()}`, {
    credentials: 'include',
  });
  const payload = await res.json().catch(() => ({}));
  if (!res.ok || payload?.code !== 0) {
    throw new Error(String(payload?.message || payload?.detail || `请求失败(${res.status})`));
  }

  const data = payload?.data || {};
  summary.value = {
    horizon_days: Number(data?.summary?.horizon_days || rules.value.horizon_days || 30),
    item_count: Number(data?.summary?.item_count || 0),
    available_funds: Number(data?.summary?.available_funds || 0),
    payable_total: Number(data?.summary?.payable_total || 0),
    allocated_total: Number(data?.summary?.allocated_total || 0),
    shortage_total: Number(data?.summary?.shortage_total || 0),
  };
  rows.value = Array.isArray(data?.rows) ? data.rows : [];
};

const refresh = async (): Promise<void> => {
  loading.value = true;
  errorText.value = '';
  try {
    await Promise.all([loadConfig(), loadSuggestions()]);
    statusText.value = '';
  } catch (err) {
    errorText.value = err instanceof Error ? err.message : '应付款优先级建议加载失败';
    rows.value = [];
  } finally {
    loading.value = false;
  }
};

const saveRules = async (): Promise<void> => {
  saving.value = true;
  errorText.value = '';
  statusText.value = '';
  try {
    const payload = {
      ...rules.value,
      strategic_suppliers: parseTextList(strategicSuppliersText.value),
      strategic_keywords: parseTextList(strategicKeywordsText.value),
      hard_protect_keywords: parseTextList(hardProtectKeywordsText.value),
    };

    const res = await fetch(`${apiBase}/api/v1/contracts/payable/priority/config`, {
      method: 'PATCH',
      headers: { 'Content-Type': 'application/json' },
      credentials: 'include',
      body: JSON.stringify(payload),
    });
    const json = await res.json().catch(() => ({}));
    if (!res.ok || json?.code !== 0) {
      throw new Error(String(json?.message || json?.detail || `保存失败(${res.status})`));
    }

    statusText.value = '优先级规则已更新';
    await refresh();
  } catch (err) {
    errorText.value = err instanceof Error ? err.message : '保存优先级规则失败';
  } finally {
    saving.value = false;
  }
};

onMounted(() => {
  refresh();
});
</script>

<template>
  <section class="ppc-panel">
    <header class="ppc-head">
      <div>
        <p class="eyebrow">应付款管理</p>
        <h4>应付款优先级规则配置</h4>
      </div>
      <div class="ppc-actions">
        <button type="button" class="ppc-btn" :disabled="loading" @click="refresh">刷新建议</button>
        <button type="button" class="ppc-btn primary" :disabled="saving" @click="saveRules">保存规则</button>
      </div>
    </header>

    <section class="ppc-form-grid">
      <label>
        提前提醒天数
        <input v-model.number="rules.remind_days" type="number" min="1" max="60" />
      </label>
      <label>
        排序观察窗口（天）
        <input v-model.number="rules.horizon_days" type="number" min="1" max="120" />
      </label>
      <label>
        资金保底比例
        <input v-model.number="rules.minimum_reserve_ratio" type="number" min="0" max="0.95" step="0.01" />
      </label>
      <label>
        可用资金（0=系统自动）
        <input v-model.number="availableFunds" type="number" min="0" step="1000" />
      </label>
      <label>
        逾期权重
        <input v-model.number="rules.overdue_weight" type="number" min="0" max="300" />
      </label>
      <label>
        临期权重
        <input v-model.number="rules.due_soon_weight" type="number" min="0" max="300" />
      </label>
      <label>
        战略保障权重
        <input v-model.number="rules.strategic_weight" type="number" min="0" max="300" />
      </label>
      <label>
        刚性支出权重
        <input v-model.number="rules.hard_protect_weight" type="number" min="0" max="300" />
      </label>
      <label>
        大额付款权重
        <input v-model.number="rules.large_amount_weight" type="number" min="0" max="300" />
      </label>
      <label class="wide">
        战略供应商清单（逗号或换行）
        <textarea v-model="strategicSuppliersText" rows="2" placeholder="例如：中储物流, 京东供应链" />
      </label>
      <label class="wide">
        战略识别关键词
        <input v-model="strategicKeywordsText" type="text" placeholder="例如：战略,核心,一级供应商" />
      </label>
      <label class="wide">
        刚性支出关键词
        <input v-model="hardProtectKeywordsText" type="text" placeholder="例如：税,工资,社保,公积金" />
      </label>
    </section>

    <section class="ppc-kpis">
      <article class="ppc-kpi"><span>参与排序条目</span><strong>{{ summary.item_count }}</strong></article>
      <article class="ppc-kpi"><span>可用资金</span><strong>{{ money(summary.available_funds) }}</strong></article>
      <article class="ppc-kpi"><span>应付总额</span><strong>{{ money(summary.payable_total) }}</strong></article>
      <article class="ppc-kpi"><span>建议支付</span><strong>{{ money(summary.allocated_total) }}</strong></article>
      <article class="ppc-kpi"><span>资金缺口</span><strong class="warn">{{ money(summary.shortage_total) }}</strong></article>
    </section>

    <section class="ppc-table-card">
      <div class="ppc-table-wrap">
        <table class="ppc-table">
          <thead>
            <tr>
              <th>顺序</th>
              <th>合同/供应商</th>
              <th>应付金额</th>
              <th>优先级</th>
              <th>到期</th>
              <th>优先原因</th>
              <th>建议支付</th>
              <th>未覆盖</th>
            </tr>
          </thead>
          <tbody>
            <tr v-if="!rows.length">
              <td colspan="8" class="empty">暂无优先级排序结果</td>
            </tr>
            <tr v-for="row in rows" :key="row.bill_id">
              <td>{{ row.order_no }}</td>
              <td>
                <div>{{ row.contract_title || `合同-${row.contract_id}` }}</div>
                <div class="sub">{{ row.supplier_name || '-' }}<span v-if="row.strategic_supplier"> · 战略保障</span></div>
              </td>
              <td>{{ money(row.amount) }}</td>
              <td><span class="badge" :class="row.priority.toLowerCase()">{{ row.priority }}</span> · {{ row.priority_score }}</td>
              <td>
                {{ row.planned_pay_date || '未设置' }}
                <div class="sub">{{ dueText(row.days_to_pay) }}</div>
              </td>
              <td :title="row.priority_reason || ''">{{ row.priority_reason || '-' }}</td>
              <td>{{ money(row.recommended_pay_amount) }}</td>
              <td>{{ money(row.uncovered_amount) }}</td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>

    <div v-if="loading" class="ppc-state">正在加载应付款优先级建议...</div>
    <div v-if="errorText" class="ppc-state err">{{ errorText }}</div>
    <div v-if="statusText" class="ppc-state ok">{{ statusText }}</div>
  </section>
</template>

<style scoped>
.ppc-panel {
  margin-top: 12px;
  border: 1px solid #c9cdd4;
  border-radius: 4px;
  background: #fff;
  padding: 12px;
  display: grid;
  gap: 10px;
}

.ppc-head {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 8px;
}

.ppc-head h4 {
  margin: 4px 0 0;
  color: #1d2129;
}

.ppc-actions {
  display: inline-flex;
  gap: 8px;
}

.ppc-btn {
  height: 30px;
  border: 1px solid #c9cdd4;
  border-radius: 4px;
  background: #f7f8fa;
  color: #1d2129;
  font-size: 0.76rem;
  padding: 0 10px;
  cursor: pointer;
}

.ppc-btn.primary {
  border-color: #165dff;
  background: #165dff;
  color: #fff;
}

.ppc-form-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 8px;
}

.ppc-form-grid label {
  display: grid;
  gap: 5px;
  color: #1d2129;
  font-size: 0.74rem;
}

.ppc-form-grid input,
.ppc-form-grid textarea {
  border: 1px solid #c9cdd4;
  border-radius: 4px;
  background: #fff;
  color: #1d2129;
  padding: 6px 8px;
}

.ppc-form-grid .wide {
  grid-column: span 2;
}

.ppc-kpis {
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: 8px;
}

.ppc-kpi {
  border: 1px solid #c9cdd4;
  border-radius: 4px;
  background: #f7f8fa;
  padding: 8px;
}

.ppc-kpi span {
  color: #4e5969;
  font-size: 0.72rem;
}

.ppc-kpi strong {
  display: block;
  margin-top: 4px;
  color: #165dff;
  font-size: 0.88rem;
}

.ppc-kpi strong.warn {
  color: #165dff;
}

.ppc-table-card {
  border: 1px solid #c9cdd4;
  border-radius: 4px;
  background: #fff;
  padding: 10px;
}

.ppc-table-wrap {
  max-height: 500px;
  overflow: auto;
}

.ppc-table {
  width: 100%;
  border-collapse: collapse;
  font-size: 0.76rem;
}

.ppc-table th,
.ppc-table td {
  border-bottom: 1px solid #e5e6eb;
  text-align: left;
  padding: 7px 8px;
  vertical-align: top;
}

.ppc-table th {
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

.badge.p0,
.badge.p1 {
  color: #165dff;
  border-color: #bedaff;
  background: #e8f3ff;
}

.badge.p2,
.badge.p3 {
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

.ppc-state {
  font-size: 0.76rem;
  color: #1d2129;
}

.ppc-state.err {
  color: #165dff;
}

.ppc-state.ok {
  color: #2f7d55;
}

@media (max-width: 1280px) {
  .ppc-form-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .ppc-form-grid .wide {
    grid-column: span 2;
  }

  .ppc-kpis {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
</style>
