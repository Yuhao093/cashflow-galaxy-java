<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';

type IdleAccount = {
  account_tail: string;
  bank_name: string;
  company_short: string;
  balance: number;
  tx_count: number;
  avg_daily_outflow: number;
  reserve_need: number;
  idle_amount: number;
  idle_ratio: number;
  movement_frequency: number;
  last_tx_date: string;
};

type Suggestion = {
  account_tail: string;
  company_short: string;
  bank_name: string;
  idle_amount: number;
  product: string;
  liquidity: string;
  annual_rate_hint: number;
  expected_annual_income: number;
  reason: string;
};

type CompanyRow = {
  company_short: string;
  account_count: number;
  balance_total: number;
  idle_amount_total: number;
  reserve_need: number;
  surplus: number;
  gap: number;
};

type PoolPlan = {
  from_company: string;
  to_company: string;
  amount: number;
  reason: string;
};

type Summary = {
  lookback_days: number;
  reserve_days: number;
  min_idle_balance: number;
  annual_yield_rate: number;
  total_balance: number;
  idle_funds_total: number;
  idle_account_count: number;
  idle_ratio: number;
  potential_annual_income: number;
};

const apiBase = (import.meta.env.VITE_API_BASE ?? '').replace(/\/$/, '');

const loading = ref(false);
const errorText = ref('');
const lookbackDays = ref(30);
const reserveDays = ref(7);
const minIdleBalance = ref(100000);
const annualYieldRate = ref(0.018);

const summary = ref<Summary>({
  lookback_days: 30,
  reserve_days: 7,
  min_idle_balance: 100000,
  annual_yield_rate: 0.018,
  total_balance: 0,
  idle_funds_total: 0,
  idle_account_count: 0,
  idle_ratio: 0,
  potential_annual_income: 0,
});

const idleAccounts = ref<IdleAccount[]>([]);
const shortTermSuggestions = ref<Suggestion[]>([]);
const companyRows = ref<CompanyRow[]>([]);
const poolPlans = ref<PoolPlan[]>([]);
const totalPoolAmount = ref(0);
const remainingGap = ref(0);

const hasIdleFunds = computed(() => Number(summary.value.idle_funds_total || 0) > 0.01);

const money = (v: number): string => {
  const n = Number(v || 0);
  return `¥${n.toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`;
};

const percent = (v: number): string => `${(Number(v || 0) * 100).toFixed(1)}%`;

const loadIdleFunds = async (): Promise<void> => {
  loading.value = true;
  errorText.value = '';
  try {
    const q = new URLSearchParams();
    q.set('lookback_days', String(Number(lookbackDays.value || 30)));
    q.set('reserve_days', String(Number(reserveDays.value || 7)));
    q.set('min_idle_balance', String(Number(minIdleBalance.value || 0)));
    q.set('annual_yield_rate', String(Number(annualYieldRate.value || 0)));

    const res = await fetch(`${apiBase}/api/v1/contracts/cash-dispatch/idle-funds-management?${q.toString()}`, {
      credentials: 'include',
    });
    const payload = await res.json().catch(() => ({}));
    if (!res.ok || payload?.code !== 0) {
      throw new Error(String(payload?.message || payload?.detail || `请求失败(${res.status})`));
    }

    const data = payload?.data || {};
    summary.value = {
      lookback_days: Number(data?.summary?.lookback_days || 30),
      reserve_days: Number(data?.summary?.reserve_days || 7),
      min_idle_balance: Number(data?.summary?.min_idle_balance || 0),
      annual_yield_rate: Number(data?.summary?.annual_yield_rate || 0),
      total_balance: Number(data?.summary?.total_balance || 0),
      idle_funds_total: Number(data?.summary?.idle_funds_total || 0),
      idle_account_count: Number(data?.summary?.idle_account_count || 0),
      idle_ratio: Number(data?.summary?.idle_ratio || 0),
      potential_annual_income: Number(data?.summary?.potential_annual_income || 0),
    };

    idleAccounts.value = Array.isArray(data?.idle_accounts) ? data.idle_accounts : [];
    shortTermSuggestions.value = Array.isArray(data?.short_term_suggestions) ? data.short_term_suggestions : [];
    companyRows.value = Array.isArray(data?.cash_pool_support?.company_rows) ? data.cash_pool_support.company_rows : [];
    poolPlans.value = Array.isArray(data?.cash_pool_support?.pool_plans) ? data.cash_pool_support.pool_plans : [];
    totalPoolAmount.value = Number(data?.cash_pool_support?.total_pool_amount || 0);
    remainingGap.value = Number(data?.cash_pool_support?.remaining_gap || 0);
  } catch (err) {
    errorText.value = err instanceof Error ? err.message : '闲置资金管理数据加载失败';
    idleAccounts.value = [];
    shortTermSuggestions.value = [];
    companyRows.value = [];
    poolPlans.value = [];
    totalPoolAmount.value = 0;
    remainingGap.value = 0;
  } finally {
    loading.value = false;
  }
};

onMounted(() => {
  loadIdleFunds();
});
</script>

<template>
  <section class="ifm-panel">
    <header class="ifm-head">
      <div>
        <p class="eyebrow">现金流优化调度</p>
        <h4>闲置资金管理</h4>
      </div>
      <div class="ifm-tools">
        <label>
          回看周期(天)
          <input v-model.number="lookbackDays" type="number" min="7" max="120" />
        </label>
        <label>
          保底天数
          <input v-model.number="reserveDays" type="number" min="1" max="30" />
        </label>
        <label>
          最小闲置余额
          <input v-model.number="minIdleBalance" type="number" min="0" step="10000" />
        </label>
        <label>
          年化收益率
          <input v-model.number="annualYieldRate" type="number" min="0" max="0.2" step="0.001" />
        </label>
        <button type="button" class="ifm-btn" :disabled="loading" @click="loadIdleFunds">更新分析</button>
      </div>
    </header>

    <section class="ifm-kpis">
      <article class="ifm-kpi"><span>账户总余额</span><strong>{{ money(summary.total_balance) }}</strong></article>
      <article class="ifm-kpi"><span>闲置资金总额</span><strong>{{ money(summary.idle_funds_total) }}</strong></article>
      <article class="ifm-kpi"><span>闲置账户数</span><strong>{{ summary.idle_account_count }}</strong></article>
      <article class="ifm-kpi"><span>闲置占比</span><strong>{{ percent(summary.idle_ratio) }}</strong></article>
      <article class="ifm-kpi"><span>潜在年化收益</span><strong>{{ money(summary.potential_annual_income) }}</strong></article>
    </section>

    <section class="ifm-alert" :class="hasIdleFunds ? 'ok' : 'warn'">
      <template v-if="hasIdleFunds">
        已识别闲置资金 {{ money(summary.idle_funds_total) }}，建议结合理财与现金池归集方案提升资金使用效率。
      </template>
      <template v-else>
        当前未识别出显著闲置资金，可调整参数后重新评估。
      </template>
    </section>

    <section class="ifm-block">
      <div class="section-title">
        <p class="eyebrow">闲置识别</p>
        <h5>闲置资金识别与规模统计</h5>
      </div>
      <div class="table-wrap">
        <table class="ifm-table">
          <thead>
            <tr>
              <th>公司/账户</th>
              <th>当前余额</th>
              <th>保底需求</th>
              <th>闲置金额</th>
              <th>闲置占比</th>
              <th>近期开支频率</th>
              <th>最近交易日</th>
            </tr>
          </thead>
          <tbody>
            <tr v-if="!idleAccounts.length">
              <td colspan="7" class="empty">暂无闲置账户数据</td>
            </tr>
            <tr v-for="row in idleAccounts" :key="`${row.account_tail}-${row.bank_name}`">
              <td>
                <div class="cell-main">{{ row.company_short || '未映射公司' }} / {{ row.bank_name }} ****{{ row.account_tail }}</div>
              </td>
              <td>{{ money(row.balance) }}</td>
              <td>{{ money(row.reserve_need) }}</td>
              <td>{{ money(row.idle_amount) }}</td>
              <td>{{ percent(row.idle_ratio) }}</td>
              <td>{{ (Number(row.movement_frequency || 0)).toFixed(2) }}/天</td>
              <td>{{ row.last_tx_date || '-' }}</td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>

    <section class="ifm-grid">
      <article class="ifm-block">
        <div class="section-title">
          <p class="eyebrow">增值策略</p>
          <h5>短期理财/存款建议</h5>
        </div>
        <div class="suggestion-cards" v-if="shortTermSuggestions.length">
          <article class="suggestion-card" v-for="row in shortTermSuggestions" :key="`${row.account_tail}-${row.product}`">
            <div class="suggestion-head">{{ row.company_short }} / {{ row.bank_name }} ****{{ row.account_tail }}</div>
            <div class="suggestion-amount">建议配置 {{ money(row.idle_amount) }}</div>
            <div class="suggestion-kv">产品：{{ row.product }} · 流动性：{{ row.liquidity }}</div>
            <div class="suggestion-kv">年化参考：{{ percent(row.annual_rate_hint) }} · 潜在年收益：{{ money(row.expected_annual_income) }}</div>
            <div class="suggestion-reason" :title="row.reason">{{ row.reason }}</div>
          </article>
        </div>
        <p v-else class="empty">暂无短期理财建议</p>
      </article>

      <article class="ifm-block">
        <div class="section-title">
          <p class="eyebrow">现金池</p>
          <h5>资金归集（现金池）方案支持</h5>
        </div>
        <p class="helper">建议归集总额：{{ money(totalPoolAmount) }}<span v-if="Number(remainingGap) > 0.01">，剩余缺口：{{ money(remainingGap) }}</span></p>

        <div class="table-wrap company-wrap">
          <table class="ifm-table compact">
            <thead>
              <tr>
                <th>子公司</th>
                <th>账户数</th>
                <th>总余额</th>
                <th>闲置总额</th>
                <th>保底需求</th>
              </tr>
            </thead>
            <tbody>
              <tr v-if="!companyRows.length">
                <td colspan="5" class="empty">暂无公司资金数据</td>
              </tr>
              <tr v-for="row in companyRows" :key="row.company_short">
                <td>{{ row.company_short }}</td>
                <td>{{ row.account_count }}</td>
                <td>{{ money(row.balance_total) }}</td>
                <td>{{ money(row.idle_amount_total) }}</td>
                <td>{{ money(row.reserve_need) }}</td>
              </tr>
            </tbody>
          </table>
        </div>

        <h6>归集方案清单</h6>
        <div class="pool-plan-cards" v-if="poolPlans.length">
          <article class="pool-plan-card" v-for="(row, idx) in poolPlans" :key="`${row.from_company}-${row.to_company}-${idx}`">
            <div class="route">{{ row.from_company }} → {{ row.to_company }}</div>
            <div class="amount">归集建议 {{ money(row.amount) }}</div>
            <div class="reason" :title="row.reason">{{ row.reason }}</div>
          </article>
        </div>
        <p v-else class="empty">暂无可执行现金池归集方案</p>
      </article>
    </section>

    <div v-if="loading" class="state">正在计算闲置资金管理方案...</div>
    <div v-if="errorText" class="state err">{{ errorText }}</div>
  </section>
</template>

<style scoped>
.ifm-panel {
  margin-top: 12px;
  border: 1px solid #c9cdd4;
  border-radius: 6px;
  background: #fff;
  padding: 12px;
  display: grid;
  gap: 12px;
}

.ifm-head {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 12px;
}

.ifm-head h4 {
  margin: 4px 0 0;
  color: #1d2129;
}

.ifm-tools {
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: 8px;
  align-items: end;
}

.ifm-tools label {
  display: grid;
  gap: 4px;
  color: #1d2129;
  font-size: 0.74rem;
}

.ifm-tools input {
  border: 1px solid #c9cdd4;
  border-radius: 4px;
  background: #fff;
  color: #1d2129;
  padding: 6px 8px;
}

.ifm-btn {
  height: 30px;
  border: 1px solid #165dff;
  border-radius: 4px;
  background: #165dff;
  color: #fff;
  font-size: 0.76rem;
  padding: 0 10px;
  cursor: pointer;
}

.ifm-kpis {
  display: flex;
  gap: 10px;
  overflow-x: auto;
  overflow-y: hidden;
  padding-bottom: 4px;
}

.ifm-kpi {
  flex: 0 0 218px;
  min-height: 84px;
  border: 1px solid #e5e6eb;
  border-radius: 8px;
  padding: 8px;
  display: grid;
  gap: 4px;
  align-content: space-between;
  background: var(--cf-inset);
}

.ifm-kpi span {
  color: #4e5969;
  font-size: 0.72rem;
}

.ifm-kpi strong {
  color: #1d2129;
  font-size: 0.9rem;
}

.ifm-alert {
  border-radius: 4px;
  padding: 8px 10px;
  font-size: 0.8rem;
}

.ifm-alert.ok {
  border: 1px solid #b9d9c3;
  background: #f0fbf4;
  color: #2f6c48;
}

.ifm-alert.warn {
  border: 1px solid #c9cdd4;
  background: #f7f8fa;
  color: #1d2129;
}

.ifm-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(440px, 1fr));
  gap: 10px;
}

.ifm-block {
  border: 1px solid #e5e6eb;
  border-radius: 4px;
  padding: 10px;
  background: #ffffff;
  min-width: 0;
}

.section-title h5 {
  margin: 2px 0 8px;
  color: #1d2129;
}

.table-wrap {
  width: 100%;
  overflow-x: auto;
}

.company-wrap {
  max-height: 220px;
}

.ifm-table {
  width: 100%;
  min-width: 920px;
  border-collapse: collapse;
}

.ifm-table.compact {
  min-width: 580px;
}

.ifm-table th,
.ifm-table td {
  border-bottom: 1px solid #e5e6eb;
  padding: 7px 8px;
  text-align: left;
  color: #1d2129;
  font-size: 0.74rem;
  white-space: nowrap;
}

.ifm-table th {
  background: #f7f8fa;
  color: #1d2129;
  font-weight: 600;
}

.cell-main {
  color: #1d2129;
  font-weight: 600;
}

.suggestion-cards,
.pool-plan-cards {
  display: flex;
  gap: 10px;
  overflow-x: auto;
  overflow-y: hidden;
  padding-bottom: 4px;
  margin: 6px 0 8px;
}

.suggestion-card,
.pool-plan-card {
  flex: 0 0 290px;
  min-height: 126px;
  border: 1px solid #e5e6eb;
  border-radius: 8px;
  background: var(--cf-inset);
  padding: 10px;
  display: grid;
  align-content: start;
  gap: 6px;
}

.suggestion-head,
.route {
  color: #1d2129;
  font-size: 0.78rem;
  font-weight: 700;
}

.suggestion-amount,
.amount {
  color: #165dff;
  font-size: 0.82rem;
  font-weight: 700;
}

.suggestion-kv,
.reason,
.suggestion-reason,
.helper,
.state {
  color: #1d2129;
  font-size: 0.73rem;
  line-height: 1.45;
}

.empty {
  color: #4e5969;
  font-size: 0.74rem;
}

.state.err {
  color: #165dff;
}

@media (max-width: 1180px) {
  .ifm-head {
    flex-direction: column;
  }

  .ifm-tools {
    width: 100%;
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .ifm-grid {
    grid-template-columns: 1fr;
  }
}

@media (max-width: 720px) {
  .ifm-tools {
    grid-template-columns: 1fr;
  }

  .ifm-kpi {
    flex-basis: 188px;
  }

  .suggestion-card,
  .pool-plan-card {
    flex-basis: 238px;
  }
}
</style>
