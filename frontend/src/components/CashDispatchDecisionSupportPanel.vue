<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';

type Summary = {
  horizon_weeks: number;
  opening_balance: number;
  reserve_need_weekly: number;
  projected_max_gap: number;
  risky_weeks: number;
  receivable_total_12w: number;
  payable_total_12w: number;
  daily_requirement: number;
  min_reserve_ratio: number;
};

type ForecastWeek = {
  week_index: number;
  label: string;
  start_date: string;
  end_date: string;
  receivable_expected: number;
  payable_expected: number;
  net_flow: number;
  projected_balance: number;
  reserve_need: number;
  gap: number;
  risk_level: 'low' | 'medium' | 'high';
};

type CauseAnalysis = {
  receivable_delay_amount: number;
  receivable_delay_ratio: number;
  payable_concentration_ratio: number;
  overdue_payable_amount: number;
  top_delayed_receivables: Array<{
    contract_id: number;
    contract_title: string;
    customer_name: string;
    amount: number;
    days_overdue: number;
  }>;
  top_payable_peak_weeks: Array<{
    week_index: number;
    label: string;
    payable: number;
    ratio: number;
  }>;
};

type TransferData = {
  company_balances: Array<{
    company_short: string;
    balance: number;
    account_count: number;
  }>;
  recommendations: Array<{
    from_company: string;
    to_company: string;
    amount: number;
    reason: string;
  }>;
  uncovered_gap: number;
  avg_company_balance: number;
};

const apiBase = (import.meta.env.VITE_API_BASE ?? '').replace(/\/$/, '');

const loading = ref(false);
const errorText = ref('');
const horizonWeeks = ref(12);
const dailyRequirement = ref(300000);
const reserveRatio = ref(0.3);

const summary = ref<Summary>({
  horizon_weeks: 12,
  opening_balance: 0,
  reserve_need_weekly: 0,
  projected_max_gap: 0,
  risky_weeks: 0,
  receivable_total_12w: 0,
  payable_total_12w: 0,
  daily_requirement: 300000,
  min_reserve_ratio: 0.3,
});

const forecastWeeks = ref<ForecastWeek[]>([]);
const causeAnalysis = ref<CauseAnalysis>({
  receivable_delay_amount: 0,
  receivable_delay_ratio: 0,
  payable_concentration_ratio: 0,
  overdue_payable_amount: 0,
  top_delayed_receivables: [],
  top_payable_peak_weeks: [],
});
const transferData = ref<TransferData>({
  company_balances: [],
  recommendations: [],
  uncovered_gap: 0,
  avg_company_balance: 0,
});

const hasGap = computed(() => Number(summary.value.projected_max_gap || 0) > 0.01);

const money = (v: number): string => {
  const n = Number(v || 0);
  return `¥${n.toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`;
};

const percent = (v: number): string => `${(Number(v || 0) * 100).toFixed(1)}%`;

const riskText = (risk: ForecastWeek['risk_level']): string => {
  if (risk === 'high') return '高风险';
  if (risk === 'medium') return '关注';
  return '稳态';
};

const cleanedSuggestionReason = (reason: string): string => {
  const raw = String(reason || '').trim();
  return raw
    .replace(/基于子公司余额余缺互补，?优先覆盖未来12周资金缺口。?/g, '')
    .replace(/基于子公司余额余缺互补，?优先覆盖未来12/g, '')
    .trim();
};

const companyColor = (name: string): string => {
  const palette = ['#165dff', '#2f6c48', '#165dff', '#8a5b1f', '#6b4e97', '#165dff', '#1f6b73', '#7c3f1c'];
  const text = String(name || '');
  let hash = 0;
  for (let i = 0; i < text.length; i += 1) {
    hash = (hash * 31 + text.charCodeAt(i)) >>> 0;
  }
  return palette[hash % palette.length];
};

const loadDecisionSupport = async (): Promise<void> => {
  loading.value = true;
  errorText.value = '';
  try {
    const q = new URLSearchParams();
    q.set('horizon_weeks', String(Number(horizonWeeks.value || 12)));
    q.set('daily_requirement', String(Number(dailyRequirement.value || 0)));
    q.set('min_reserve_ratio', String(Number(reserveRatio.value || 0)));

    const res = await fetch(`${apiBase}/api/v1/contracts/cash-dispatch/decision-support?${q.toString()}`, {
      credentials: 'include',
    });
    const payload = await res.json().catch(() => ({}));
    if (!res.ok || payload?.code !== 0) {
      throw new Error(String(payload?.message || payload?.detail || `请求失败(${res.status})`));
    }

    const data = payload?.data || {};
    summary.value = {
      horizon_weeks: Number(data?.summary?.horizon_weeks || 12),
      opening_balance: Number(data?.summary?.opening_balance || 0),
      reserve_need_weekly: Number(data?.summary?.reserve_need_weekly || 0),
      projected_max_gap: Number(data?.summary?.projected_max_gap || 0),
      risky_weeks: Number(data?.summary?.risky_weeks || 0),
      receivable_total_12w: Number(data?.summary?.receivable_total_12w || 0),
      payable_total_12w: Number(data?.summary?.payable_total_12w || 0),
      daily_requirement: Number(data?.summary?.daily_requirement || 0),
      min_reserve_ratio: Number(data?.summary?.min_reserve_ratio || 0),
    };
    forecastWeeks.value = Array.isArray(data?.forecast_weeks) ? data.forecast_weeks : [];
    causeAnalysis.value = {
      receivable_delay_amount: Number(data?.cause_analysis?.receivable_delay_amount || 0),
      receivable_delay_ratio: Number(data?.cause_analysis?.receivable_delay_ratio || 0),
      payable_concentration_ratio: Number(data?.cause_analysis?.payable_concentration_ratio || 0),
      overdue_payable_amount: Number(data?.cause_analysis?.overdue_payable_amount || 0),
      top_delayed_receivables: Array.isArray(data?.cause_analysis?.top_delayed_receivables)
        ? data.cause_analysis.top_delayed_receivables
        : [],
      top_payable_peak_weeks: Array.isArray(data?.cause_analysis?.top_payable_peak_weeks)
        ? data.cause_analysis.top_payable_peak_weeks
        : [],
    };
    transferData.value = {
      company_balances: Array.isArray(data?.transfer_suggestions?.company_balances)
        ? data.transfer_suggestions.company_balances
        : [],
      recommendations: Array.isArray(data?.transfer_suggestions?.recommendations)
        ? data.transfer_suggestions.recommendations
        : [],
      uncovered_gap: Number(data?.transfer_suggestions?.uncovered_gap || 0),
      avg_company_balance: Number(data?.transfer_suggestions?.avg_company_balance || 0),
    };
  } catch (err) {
    errorText.value = err instanceof Error ? err.message : '资金调度决策数据加载失败';
    forecastWeeks.value = [];
  } finally {
    loading.value = false;
  }
};

onMounted(() => {
  loadDecisionSupport();
});
</script>

<template>
  <section class="dispatch-panel">
    <header class="dispatch-head">
      <div>
        <p class="eyebrow">现金流优化调度</p>
        <h4>资金调度决策支持</h4>
      </div>
      <div class="dispatch-tools">
        <label>
          预测窗口(周)
          <input v-model.number="horizonWeeks" type="number" min="4" max="24" />
        </label>
        <label>
          日常资金需求
          <input v-model.number="dailyRequirement" type="number" min="0" step="10000" />
        </label>
        <label>
          保底比例
          <input v-model.number="reserveRatio" type="number" min="0" max="0.95" step="0.05" />
        </label>
        <button type="button" class="dispatch-btn" :disabled="loading" @click="loadDecisionSupport">更新决策</button>
      </div>
    </header>

    <section class="dispatch-kpis">
      <article class="dispatch-kpi"><span>期初余额</span><strong>{{ money(summary.opening_balance) }}</strong></article>
      <article class="dispatch-kpi"><span>周保底资金</span><strong>{{ money(summary.reserve_need_weekly) }}</strong></article>
      <article class="dispatch-kpi"><span>12周应收</span><strong>{{ money(summary.receivable_total_12w) }}</strong></article>
      <article class="dispatch-kpi"><span>12周应付</span><strong>{{ money(summary.payable_total_12w) }}</strong></article>
      <article class="dispatch-kpi"><span>预计最大缺口</span><strong>{{ money(summary.projected_max_gap) }}</strong></article>
      <article class="dispatch-kpi"><span>风险周数</span><strong>{{ summary.risky_weeks }}</strong></article>
    </section>

    <section class="dispatch-alert" :class="hasGap ? 'danger' : 'ok'">
      <template v-if="hasGap">
        预测显示未来{{ summary.horizon_weeks }}周存在资金缺口，建议优先处理应收延迟并执行内部调拨。
      </template>
      <template v-else>
        预测显示未来{{ summary.horizon_weeks }}周现金流总体可覆盖资金保底需求。
      </template>
    </section>

    <section class="dispatch-block">
      <div class="section-title">
        <p class="eyebrow">缺口预测</p>
        <h5>12周资金缺口预测</h5>
      </div>
      <div class="table-wrap forecast-table-wrap">
        <table class="dispatch-table">
          <thead>
            <tr>
              <th>周次</th>
              <th>日期范围</th>
              <th>预计应收</th>
              <th>预计应付</th>
              <th>净流量</th>
              <th>预测余额</th>
              <th>缺口</th>
              <th>风险等级</th>
            </tr>
          </thead>
          <tbody>
            <tr v-if="!forecastWeeks.length">
              <td colspan="8" class="empty">暂无预测数据</td>
            </tr>
            <tr v-for="row in forecastWeeks" :key="row.week_index">
              <td>{{ row.label }}</td>
              <td>{{ row.start_date }} ~ {{ row.end_date }}</td>
              <td>{{ money(row.receivable_expected) }}</td>
              <td>{{ money(row.payable_expected) }}</td>
              <td :class="Number(row.net_flow) < 0 ? 'neg' : 'pos'">{{ money(row.net_flow) }}</td>
              <td>{{ money(row.projected_balance) }}</td>
              <td>{{ money(row.gap) }}</td>
              <td>
                <span class="risk" :class="row.risk_level">{{ riskText(row.risk_level) }}</span>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>

    <section class="dispatch-grid">
      <article class="dispatch-block dispatch-grid-card analysis-block">
        <div class="section-title">
          <p class="eyebrow">成因分析</p>
          <h5>缺口成因分析</h5>
        </div>
        <div class="cause-kpis">
          <div><span>应收延迟金额</span><strong>{{ money(causeAnalysis.receivable_delay_amount) }}</strong></div>
          <div><span>应收延迟占比</span><strong>{{ percent(causeAnalysis.receivable_delay_ratio) }}</strong></div>
          <div><span>应付集中度</span><strong>{{ percent(causeAnalysis.payable_concentration_ratio) }}</strong></div>
          <div><span>逾期应付金额</span><strong>{{ money(causeAnalysis.overdue_payable_amount) }}</strong></div>
        </div>
        <h6>重点延迟应收</h6>
        <div class="insight-table-wrap">
          <table class="insight-table">
            <thead>
              <tr>
                <th>合同/客户</th>
                <th>延迟金额</th>
                <th>逾期天数</th>
              </tr>
            </thead>
            <tbody>
              <tr v-if="!causeAnalysis.top_delayed_receivables.length">
                <td colspan="3" class="empty">暂无应收延迟风险</td>
              </tr>
              <tr v-for="item in causeAnalysis.top_delayed_receivables" :key="`${item.contract_id}-${item.amount}`">
                <td>
                  <div class="cell-main">{{ item.contract_title || `合同-${item.contract_id}` }}</div>
                  <div class="cell-sub">{{ item.customer_name || '未知客户' }}</div>
                </td>
                <td>{{ money(item.amount) }}</td>
                <td>逾期{{ item.days_overdue }}天</td>
              </tr>
            </tbody>
          </table>
        </div>

        <h6>应付高峰周</h6>
        <div class="insight-table-wrap">
          <table class="insight-table compact">
            <thead>
              <tr>
                <th>周次</th>
                <th>应付金额</th>
                <th>占比</th>
              </tr>
            </thead>
            <tbody>
              <tr v-if="!causeAnalysis.top_payable_peak_weeks.length">
                <td colspan="3" class="empty">暂无应付高峰周</td>
              </tr>
              <tr v-for="item in causeAnalysis.top_payable_peak_weeks" :key="item.week_index">
                <td>{{ item.label }}</td>
                <td>{{ money(item.payable) }}</td>
                <td>{{ percent(item.ratio) }}</td>
              </tr>
            </tbody>
          </table>
        </div>
      </article>

      <article class="dispatch-block dispatch-grid-card transfer-block">
        <div class="section-title">
          <p class="eyebrow">调拨建议</p>
          <h5>内部调拨建议</h5>
        </div>
        <p class="helper">各子公司平均余额：{{ money(transferData.avg_company_balance) }}</p>
        <div class="table-wrap company-table-wrap">
          <table class="dispatch-table compact">
            <thead>
              <tr>
                <th>子公司</th>
                <th>当前余额</th>
                <th>账户数</th>
              </tr>
            </thead>
            <tbody>
              <tr v-if="!transferData.company_balances.length">
                <td colspan="3" class="empty">暂无公司余额数据</td>
              </tr>
              <tr v-for="row in transferData.company_balances" :key="row.company_short">
                <td>{{ row.company_short }}</td>
                <td>{{ money(row.balance) }}</td>
                <td>{{ row.account_count }}</td>
              </tr>
            </tbody>
          </table>
        </div>

        <h6>建议清单</h6>
        <div class="suggestion-cards" v-if="transferData.recommendations.length">
          <article class="suggestion-card" v-for="(row, idx) in transferData.recommendations" :key="`${row.from_company}-${row.to_company}-${idx}`">
            <div class="suggestion-route">
              <span :style="{ color: companyColor(row.from_company) }">{{ row.from_company }}</span>
              <span class="route-arrow"> → </span>
              <span :style="{ color: companyColor(row.to_company) }">{{ row.to_company }}</span>
            </div>
            <div class="suggestion-amount">建议调拨 {{ money(row.amount) }}</div>
            <div v-if="cleanedSuggestionReason(row.reason)" class="suggestion-reason" :title="cleanedSuggestionReason(row.reason)">
              {{ cleanedSuggestionReason(row.reason) }}
            </div>
          </article>
        </div>
        <p v-else class="empty">当前无明确内部调拨建议</p>
        <p class="helper" v-if="Number(transferData.uncovered_gap) > 0.01">
          调拨后仍有未覆盖缺口：{{ money(transferData.uncovered_gap) }}，建议同步外部融资或延后非关键支出。
        </p>
      </article>
    </section>

    <div v-if="loading" class="state">正在计算资金调度决策...</div>
    <div v-if="errorText" class="state err">{{ errorText }}</div>
  </section>
</template>

<style scoped>
.dispatch-panel {
  margin-top: 12px;
  border: 1px solid #c9cdd4;
  border-radius: 6px;
  background: #fff;
  padding: 12px;
  display: grid;
  gap: 12px;
}

.dispatch-head {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 12px;
}

.dispatch-head h4 {
  margin: 4px 0 0;
  color: #1d2129;
}

.dispatch-tools {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 8px;
  align-items: end;
}

.dispatch-tools label {
  display: grid;
  gap: 4px;
  color: #1d2129;
  font-size: 0.74rem;
}

.dispatch-tools input {
  border: 1px solid #c9cdd4;
  border-radius: 4px;
  background: #fff;
  color: #1d2129;
  padding: 6px 8px;
}

.dispatch-btn {
  height: 30px;
  border: 1px solid #165dff;
  border-radius: 4px;
  background: #165dff;
  color: #fff;
  font-size: 0.76rem;
  padding: 0 10px;
  cursor: pointer;
}

.dispatch-kpis {
  display: flex;
  gap: 10px;
  overflow-x: auto;
  overflow-y: hidden;
  padding-bottom: 4px;
  scroll-snap-type: x proximity;
}

.dispatch-kpis::-webkit-scrollbar {
  height: 6px;
}

.dispatch-kpis::-webkit-scrollbar-thumb {
  background: #c9cdd4;
  border-radius: 999px;
}

.dispatch-kpis::-webkit-scrollbar-track {
  background: #e5e6eb;
  border-radius: 999px;
}

.dispatch-kpi {
  flex: 0 0 208px;
  min-height: 86px;
  gap: 8px;
  border: 1px solid #e5e6eb;
  border-radius: 8px;
  padding: 8px;
  display: grid;
  gap: 4px;
  align-content: space-between;
  scroll-snap-align: start;
  background: var(--cf-inset);
}

.dispatch-kpi span {
  color: #4e5969;
  font-size: 0.72rem;
}

.dispatch-kpi strong {
  color: #1d2129;
  font-size: 0.9rem;
}

.dispatch-alert {
  border-radius: 4px;
  padding: 8px 10px;
  font-size: 0.8rem;
}

.dispatch-alert.ok {
  border: 1px solid #b9d9c3;
  background: #f0fbf4;
  color: #2f6c48;
}

.dispatch-alert.danger {
  border: 1px solid #bedaff;
  background: #fff4f2;
  color: #165dff;
}

.dispatch-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(440px, 1fr));
  gap: 10px;
  grid-auto-rows: 620px;
}

.dispatch-grid-card {
  height: 100%;
}

.analysis-block {
  overflow-y: auto;
}

.dispatch-block {
  border: 1px solid #e5e6eb;
  border-radius: 4px;
  padding: 10px;
  background: #ffffff;
  min-width: 0;
}

.transfer-block {
  display: flex;
  flex-direction: column;
  overflow: hidden;
}

.section-title h5 {
  margin: 2px 0 8px;
  color: #1d2129;
}

.table-wrap {
  width: 100%;
  overflow-x: auto;
}

.forecast-table-wrap {
  max-height: 264px;
  overflow-y: auto;
}

.forecast-table-wrap thead th {
  position: sticky;
  top: 0;
  z-index: 1;
}

.dispatch-table {
  width: 100%;
  min-width: 920px;
  border-collapse: collapse;
}

.dispatch-table.compact {
  min-width: 420px;
}

.dispatch-table th,
.dispatch-table td {
  border-bottom: 1px solid #e5e6eb;
  padding: 7px 8px;
  text-align: left;
  color: #1d2129;
  font-size: 0.74rem;
  white-space: nowrap;
}

.dispatch-table th {
  background: #f7f8fa;
  color: #1d2129;
  font-weight: 600;
}

.dispatch-table td.empty {
  text-align: center;
  color: #4e5969;
}

.pos {
  color: #2f6c48;
}

.neg {
  color: #165dff;
}

.risk {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 52px;
  padding: 2px 8px;
  border-radius: 999px;
  font-size: 0.7rem;
}

.risk.low {
  background: #e7f6ea;
  color: #2f6c48;
}

.risk.medium {
  background: #fff3d8;
  color: #8a5b1f;
}

.risk.high {
  background: #ffe7e3;
  color: #165dff;
}

.cause-kpis {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
  margin-bottom: 8px;
}

.cause-kpis div {
  border: 1px solid #e5e6eb;
  border-radius: 4px;
  padding: 8px;
  display: grid;
  gap: 6px;
  min-height: 74px;
  align-content: space-between;
}

.cause-kpis span,
.helper,
.state {
  color: #4e5969;
  font-size: 0.74rem;
}

.cause-kpis strong {
  color: #1d2129;
  font-size: 0.86rem;
  display: block;
  line-height: 1.25;
}

.company-table-wrap {
  max-height: 220px;
}

.mini-list {
  margin: 6px 0 8px;
  padding-left: 18px;
  display: grid;
  gap: 4px;
}

.mini-list li {
  color: #1d2129;
  font-size: 0.74rem;
}

.insight-table-wrap {
  width: 100%;
  overflow-x: auto;
  margin: 6px 0 10px;
}

.insight-table {
  width: 100%;
  min-width: 420px;
  border-collapse: collapse;
}

.insight-table.compact {
  min-width: 360px;
}

.insight-table th,
.insight-table td {
  border-bottom: 1px solid #e5e6eb;
  padding: 7px 8px;
  text-align: left;
  color: #1d2129;
  font-size: 0.73rem;
  white-space: nowrap;
}

.insight-table th {
  background: #f7f8fa;
  color: #1d2129;
  font-weight: 600;
}

.cell-main {
  color: #1d2129;
  font-weight: 600;
}

.cell-sub {
  color: #4e5969;
  font-size: 0.7rem;
  margin-top: 2px;
}

.suggestion-cards {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
  overflow-x: hidden;
  overflow-y: auto;
  flex: 1;
  min-height: 0;
  padding-right: 4px;
  padding-bottom: 4px;
  margin: 4px 0 8px;
}

.suggestion-cards::-webkit-scrollbar {
  width: 6px;
}

.suggestion-cards::-webkit-scrollbar-thumb {
  background: #c9cdd4;
  border-radius: 999px;
}

.suggestion-cards::-webkit-scrollbar-track {
  background: #e5e6eb;
  border-radius: 999px;
}

.suggestion-card {
  min-height: 96px;
  border: 1px solid #e5e6eb;
  border-radius: 8px;
  background: var(--cf-inset);
  padding: 10px;
  display: grid;
  align-content: start;
  gap: 6px;
}

.suggestion-card:hover {
  border-color: #c9cdd4;
  box-shadow: 0 4px 10px rgba(22, 93, 255, 0.08);
}

.suggestion-route {
  font-size: 0.78rem;
  font-weight: 700;
}

.route-arrow {
  color: #1d2129;
}

.suggestion-amount {
  color: #165dff;
  font-size: 0.82rem;
  font-weight: 700;
}

.suggestion-reason {
  color: #1d2129;
  font-size: 0.73rem;
  line-height: 1.45;
  white-space: normal;
  word-break: break-word;
}

.empty {
  color: #4e5969;
  font-size: 0.74rem;
}

.state.err {
  color: #165dff;
}

@media (max-width: 1180px) {
  .dispatch-head {
    flex-direction: column;
  }

  .dispatch-tools {
    width: 100%;
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .dispatch-grid {
    grid-template-columns: 1fr;
  }

  .company-table-wrap {
    max-height: 180px;
  }
}

@media (max-width: 720px) {
  .dispatch-tools {
    grid-template-columns: 1fr;
  }

  .dispatch-kpi {
    flex-basis: 188px;
  }

  .suggestion-cards {
    grid-template-columns: 1fr;
  }
}
</style>
