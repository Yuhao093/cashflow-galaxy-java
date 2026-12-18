<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';

type Summary = {
  total_investment_scale: number;
  active_investment_count: number;
  completed_investment_count: number;
  total_available_funds: number;
  funding_gap: number;
  scale_match_ratio: number;
  scale_status: string;
};

type InvestmentProject = {
  contract_id: number;
  project_name: string;
  project_category: string;
  investor: string;
  project_owner: string;
  investment_amount: number;
  expected_recovery_date: string;
  days_to_recovery: number;
  recovery_period_years: number;
  start_date: string;
  end_date: string;
};

type ScaleAnalysis = {
  investment_projects: InvestmentProject[];
  match_assessment: {
    status: string;
    recommendation: string;
  };
};

type RecoveryAnalysis = {
  avg_recovery_period_years: number;
  estimated_irr: number;
  weighted_recovery_date: string;
};

type ForecastWeek = {
  week_index: number;
  label: string;
  start_date: string;
  end_date: string;
  investment_inflow: number;
  operational_outflow: number;
  net_flow: number;
  projected_balance: number;
  pressure_level: string;
  gap: number;
};

type CashFlowPressure = {
  horizon_weeks: number;
  opening_balance: number;
  reserve_need_weekly: number;
  max_pressure_gap: number;
  pressure_weeks: number;
  total_investment_inflow_12w: number;
  total_operational_outflow_12w: number;
  forecast_weeks: ForecastWeek[];
};

const apiBase = (import.meta.env.VITE_API_BASE ?? '').replace(/\/$/, '');

const loading = ref(false);
const errorText = ref('');

const horizonWeeks = ref(12);
const dailyRequirement = ref(300000);
const reserveRatio = ref(0.3);

const summary = ref<Summary>({
  total_investment_scale: 0,
  active_investment_count: 0,
  completed_investment_count: 0,
  total_available_funds: 0,
  funding_gap: 0,
  scale_match_ratio: 0,
  scale_status: 'warning',
});

const scaleAnalysis = ref<ScaleAnalysis>({
  investment_projects: [],
  match_assessment: {
    status: 'warning',
    recommendation: '-',
  },
});

const recoveryAnalysis = ref<RecoveryAnalysis>({
  avg_recovery_period_years: 0,
  estimated_irr: 0,
  weighted_recovery_date: '',
});

const cashFlowPressure = ref<CashFlowPressure>({
  horizon_weeks: 12,
  opening_balance: 0,
  reserve_need_weekly: 0,
  max_pressure_gap: 0,
  pressure_weeks: 0,
  total_investment_inflow_12w: 0,
  total_operational_outflow_12w: 0,
  forecast_weeks: [],
});

const visibleProjects = computed(() => scaleAnalysis.value.investment_projects.slice(0, 8));

const matchStatusText = computed(() => {
  const status = String(summary.value.scale_status || '').toLowerCase();
  if (status === 'healthy') return '匹配良好';
  if (status === 'warning') return '需关注';
  if (status === 'critical') return '资金紧张';
  return '需评估';
});

const matchStatusClass = computed(() => {
  const status = String(summary.value.scale_status || '').toLowerCase();
  if (status === 'healthy') return 'healthy';
  if (status === 'warning') return 'warning';
  return 'critical';
});

const pressureClass = (level: string): string => {
  const text = String(level || '').toLowerCase();
  if (text === 'high') return 'pressure-high';
  if (text === 'medium') return 'pressure-medium';
  return 'pressure-low';
};

const money = (v: number): string => {
  const n = Number(v || 0);
  return `¥${n.toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`;
};

const percent = (v: number): string => `${(Number(v || 0) * 100).toFixed(1)}%`;

const formatRatio = (v: number): string => {
  const n = Number(v || 0);
  return `${(n * 100).toFixed(1)}%`;
};

const formatDate = (raw: string): string => {
  const text = String(raw || '').trim();
  return text ? text.slice(0, 10) : '-';
};

const loadProjectAssessment = async (): Promise<void> => {
  loading.value = true;
  errorText.value = '';
  try {
    const q = new URLSearchParams();
    q.set('horizon_weeks', String(Number(horizonWeeks.value || 12)));
    q.set('daily_requirement', String(Number(dailyRequirement.value || 0)));
    q.set('min_reserve_ratio', String(Number(reserveRatio.value || 0)));

    const res = await fetch(`${apiBase}/api/v1/contracts/investment/project-assessment?${q.toString()}`, {
      credentials: 'include',
    });
    const payload = await res.json().catch(() => ({}));
    if (!res.ok || payload?.code !== 0) {
      throw new Error(String(payload?.message || payload?.detail || `请求失败(${res.status})`));
    }

    const data = payload?.data || {};
    summary.value = {
      total_investment_scale: Number(data?.summary?.total_investment_scale || 0),
      active_investment_count: Number(data?.summary?.active_investment_count || 0),
      completed_investment_count: Number(data?.summary?.completed_investment_count || 0),
      total_available_funds: Number(data?.summary?.total_available_funds || 0),
      funding_gap: Number(data?.summary?.funding_gap || 0),
      scale_match_ratio: Number(data?.summary?.scale_match_ratio || 0),
      scale_status: String(data?.summary?.scale_status || 'warning'),
    };
    scaleAnalysis.value = {
      investment_projects: Array.isArray(data?.scale_analysis?.investment_projects)
        ? data.scale_analysis.investment_projects
        : [],
      match_assessment: {
        status: String(data?.scale_analysis?.match_assessment?.status || summary.value.scale_status || 'warning'),
        recommendation: String(data?.scale_analysis?.match_assessment?.recommendation || '-'),
      },
    };
    recoveryAnalysis.value = {
      avg_recovery_period_years: Number(data?.recovery_analysis?.avg_recovery_period_years || 0),
      estimated_irr: Number(data?.recovery_analysis?.estimated_irr || 0),
      weighted_recovery_date: String(data?.recovery_analysis?.weighted_recovery_date || ''),
    };
    cashFlowPressure.value = {
      horizon_weeks: Number(data?.cash_flow_pressure?.horizon_weeks || horizonWeeks.value || 12),
      opening_balance: Number(data?.cash_flow_pressure?.opening_balance || 0),
      reserve_need_weekly: Number(data?.cash_flow_pressure?.reserve_need_weekly || 0),
      max_pressure_gap: Number(data?.cash_flow_pressure?.max_pressure_gap || 0),
      pressure_weeks: Number(data?.cash_flow_pressure?.pressure_weeks || 0),
      total_investment_inflow_12w: Number(data?.cash_flow_pressure?.total_investment_inflow_12w || 0),
      total_operational_outflow_12w: Number(data?.cash_flow_pressure?.total_operational_outflow_12w || 0),
      forecast_weeks: Array.isArray(data?.cash_flow_pressure?.forecast_weeks)
        ? data.cash_flow_pressure.forecast_weeks
        : [],
    };
  } catch (err) {
    errorText.value = err instanceof Error ? err.message : '投资项目现金流评估数据加载失败';
    scaleAnalysis.value = { investment_projects: [], match_assessment: { status: 'warning', recommendation: '-' } };
    recoveryAnalysis.value = { avg_recovery_period_years: 0, estimated_irr: 0, weighted_recovery_date: '' };
    cashFlowPressure.value = {
      horizon_weeks: horizonWeeks.value,
      opening_balance: 0,
      reserve_need_weekly: 0,
      max_pressure_gap: 0,
      pressure_weeks: 0,
      total_investment_inflow_12w: 0,
      total_operational_outflow_12w: 0,
      forecast_weeks: [],
    };
  } finally {
    loading.value = false;
  }
};

onMounted(() => {
  loadProjectAssessment();
});
</script>

<template>
  <section class="investment-panel">
    <header class="investment-head">
      <div>
        <p class="eyebrow">投融资风险评估与战略决策</p>
        <h4>投资项目现金流评估</h4>
        <p class="helper">覆盖投资规模匹配度、回收期与IRR测算、集团现金流压力模拟。</p>
      </div>
      <div class="investment-tools">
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
        <button type="button" class="investment-btn" :disabled="loading" @click="loadProjectAssessment">更新评估</button>
      </div>
    </header>

    <section class="investment-kpis">
      <article class="kpi-card">
        <span>投资规模</span>
        <strong>{{ money(summary.total_investment_scale) }}</strong>
      </article>
      <article class="kpi-card">
        <span>可用资金</span>
        <strong>{{ money(summary.total_available_funds) }}</strong>
      </article>
      <article class="kpi-card">
        <span>资金缺口</span>
        <strong>{{ money(summary.funding_gap) }}</strong>
      </article>
      <article class="kpi-card">
        <span>匹配度</span>
        <strong>{{ formatRatio(summary.scale_match_ratio) }}</strong>
      </article>
      <article class="kpi-card">
        <span>在投项目</span>
        <strong>{{ summary.active_investment_count }}</strong>
      </article>
      <article class="kpi-card">
        <span>已完成项目</span>
        <strong>{{ summary.completed_investment_count }}</strong>
      </article>
    </section>

    <section class="section-card">
      <div class="section-title">
        <p class="eyebrow">匹配度评估</p>
        <h5>投资规模与现有资金匹配度</h5>
      </div>
      <div class="match-grid">
        <article class="match-card status" :class="matchStatusClass">
          <span>匹配等级</span>
          <strong>{{ matchStatusText }}</strong>
          <em>匹配度 {{ formatRatio(summary.scale_match_ratio) }}</em>
        </article>
        <article class="match-card">
          <span>资金缺口</span>
          <strong>{{ money(summary.funding_gap) }}</strong>
          <em>保底需求 {{ money(cashFlowPressure.reserve_need_weekly) }}/周</em>
        </article>
        <article class="match-card note">
          <span>评估建议</span>
          <p>{{ scaleAnalysis.match_assessment.recommendation || '-' }}</p>
        </article>
      </div>

      <h6>投资项目清单</h6>
      <div class="table-wrap">
        <table class="data-table">
          <thead>
            <tr>
              <th>项目名称</th>
              <th>投资金额</th>
              <th>预计回收日期</th>
              <th>回收周期(年)</th>
            </tr>
          </thead>
          <tbody>
            <tr v-if="!visibleProjects.length">
              <td colspan="4" class="empty">暂无投资项目</td>
            </tr>
            <tr v-for="item in visibleProjects" :key="item.contract_id">
              <td class="cell-main">{{ item.project_name || item.project_category || '-' }}</td>
              <td>{{ money(item.investment_amount) }}</td>
              <td>{{ formatDate(item.expected_recovery_date) }}</td>
              <td>{{ item.recovery_period_years }}</td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>

    <section class="section-card">
      <div class="section-title">
        <p class="eyebrow">回收期与IRR</p>
        <h5>投资回收期与IRR测算</h5>
      </div>
      <div class="recovery-kpis">
        <article>
          <span>平均回收期</span>
          <strong>{{ recoveryAnalysis.avg_recovery_period_years }}年</strong>
        </article>
        <article>
          <span>估算IRR</span>
          <strong>{{ percent(recoveryAnalysis.estimated_irr) }}</strong>
        </article>
        <article>
          <span>加权回收日期</span>
          <strong>{{ formatDate(recoveryAnalysis.weighted_recovery_date) }}</strong>
        </article>
      </div>
    </section>

    <section class="section-card">
      <div class="section-title">
        <p class="eyebrow">现金流压力模拟</p>
        <h5>投资对集团现金流的压力影响</h5>
      </div>
      <div class="pressure-kpis">
        <article>
          <span>期初余额</span>
          <strong>{{ money(cashFlowPressure.opening_balance) }}</strong>
        </article>
        <article>
          <span>最大压力缺口</span>
          <strong>{{ money(cashFlowPressure.max_pressure_gap) }}</strong>
        </article>
        <article>
          <span>压力周数</span>
          <strong>{{ cashFlowPressure.pressure_weeks }}</strong>
        </article>
        <article>
          <span>投资回款(12周)</span>
          <strong>{{ money(cashFlowPressure.total_investment_inflow_12w) }}</strong>
        </article>
        <article>
          <span>经营支出(12周)</span>
          <strong>{{ money(cashFlowPressure.total_operational_outflow_12w) }}</strong>
        </article>
        <article>
          <span>预测窗口</span>
          <strong>{{ cashFlowPressure.horizon_weeks }}周</strong>
        </article>
      </div>

      <h6>周度压力模拟</h6>
      <div class="table-wrap">
        <table class="data-table compact">
          <thead>
            <tr>
              <th>周次</th>
              <th>投资回款</th>
              <th>经营支出</th>
              <th>净流量</th>
              <th>预测余额</th>
              <th>缺口</th>
              <th>压力等级</th>
            </tr>
          </thead>
          <tbody>
            <tr v-if="!cashFlowPressure.forecast_weeks.length">
              <td colspan="7" class="empty">暂无预测数据</td>
            </tr>
            <tr v-for="week in cashFlowPressure.forecast_weeks" :key="week.week_index">
              <td>{{ week.label }}</td>
              <td>{{ money(week.investment_inflow) }}</td>
              <td>{{ money(week.operational_outflow) }}</td>
              <td :class="Number(week.net_flow) < 0 ? 'neg' : 'pos'">{{ money(week.net_flow) }}</td>
              <td>{{ money(week.projected_balance) }}</td>
              <td>{{ money(week.gap) }}</td>
              <td><span class="pressure-pill" :class="pressureClass(week.pressure_level)">{{ week.pressure_level }}</span></td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>

    <div v-if="loading" class="state">正在加载投资项目现金流评估数据...</div>
    <div v-if="errorText" class="state err">{{ errorText }}</div>
  </section>
</template>

<style scoped>
.investment-panel {
  margin-top: 12px;
  border: 1px solid #c9cdd4;
  border-radius: 6px;
  background: #fff;
  padding: 12px;
  display: grid;
  gap: 12px;
}

.investment-head {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 12px;
}

.investment-head h4 {
  margin: 4px 0 0;
  color: #1d2129;
}

.investment-tools {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px;
  align-items: end;
}

.investment-tools label {
  display: grid;
  gap: 4px;
  color: #1d2129;
  font-size: 0.74rem;
}

.investment-tools input {
  border: 1px solid #c9cdd4;
  border-radius: 4px;
  padding: 6px 8px;
  font-size: 0.78rem;
}

.investment-btn {
  height: 30px;
  border: 1px solid #165dff;
  border-radius: 4px;
  background: #165dff;
  color: #fff;
  font-size: 0.76rem;
  padding: 0 10px;
  cursor: pointer;
}

.investment-kpis {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px;
}

.kpi-card {
  border: 1px solid #e5e6eb;
  border-radius: 8px;
  padding: 10px;
  display: grid;
  gap: 4px;
  min-height: 80px;
  background: #ffffff;
}

.kpi-card span {
  color: #4e5969;
  font-size: 0.72rem;
}

.kpi-card strong {
  color: #1d2129;
  font-size: 0.92rem;
}

.section-card {
  border: 1px solid #e5e6eb;
  border-radius: 6px;
  padding: 12px;
  background: #ffffff;
  display: grid;
  gap: 10px;
}

.section-title h5 {
  margin: 2px 0 8px;
  color: #1d2129;
}

.eyebrow {
  margin: 0;
  color: #4e5969;
  font-size: 0.68rem;
  text-transform: uppercase;
  letter-spacing: 0.3px;
}

.helper {
  color: #4e5969;
  font-size: 0.76rem;
  margin: 4px 0 0;
}

.match-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px;
}

.match-card {
  border: 1px solid #e5e6eb;
  border-radius: 6px;
  padding: 10px;
  display: grid;
  gap: 6px;
  background: #fff;
  min-height: 90px;
}

.match-card span {
  color: #4e5969;
  font-size: 0.72rem;
}

.match-card strong {
  color: #1d2129;
  font-size: 0.92rem;
}

.match-card em {
  color: #4e5969;
  font-size: 0.72rem;
  font-style: normal;
}

.match-card.note p {
  margin: 0;
  color: #1d2129;
  font-size: 0.76rem;
}

.match-card.status.healthy {
  border-color: #b9d9c3;
  background: #f0fbf4;
}

.match-card.status.warning {
  border-color: #e8d9b6;
  background: #f7f8fa;
}

.match-card.status.critical {
  border-color: #bedaff;
  background: #fff4f2;
}

.table-wrap {
  width: 100%;
  overflow-x: auto;
}

.data-table {
  width: 100%;
  min-width: 480px;
  border-collapse: collapse;
}

.data-table.compact {
  min-width: 640px;
}

.data-table th,
.data-table td {
  border-bottom: 1px solid #e5e6eb;
  padding: 7px 8px;
  text-align: left;
  color: #1d2129;
  font-size: 0.73rem;
  white-space: nowrap;
}

.data-table th {
  background: #f7f8fa;
  color: #1d2129;
  font-weight: 600;
}

.data-table td.empty {
  text-align: center;
  color: #4e5969;
}

.cell-main {
  color: #1d2129;
  font-weight: 600;
}

.recovery-kpis,
.pressure-kpis {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px;
}

.recovery-kpis article,
.pressure-kpis article {
  border: 1px solid #e5e6eb;
  border-radius: 4px;
  padding: 8px;
  display: grid;
  gap: 6px;
  min-height: 64px;
  background: #fff;
}

.recovery-kpis span,
.pressure-kpis span {
  color: #4e5969;
  font-size: 0.72rem;
}

.recovery-kpis strong,
.pressure-kpis strong {
  color: #1d2129;
  font-size: 0.86rem;
}

.pressure-pill {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  padding: 2px 8px;
  border-radius: 999px;
  font-size: 0.7rem;
  font-weight: 600;
}

.pressure-high {
  background: #ffe7e3;
  color: #165dff;
}

.pressure-medium {
  background: #fff3d8;
  color: #8a5b1f;
}

.pressure-low {
  background: #e7f6ea;
  color: #2f6c48;
}

.pos {
  color: #2f6c48;
}

.neg {
  color: #165dff;
}

.empty {
  color: #4e5969;
  font-size: 0.74rem;
}

.state {
  padding: 10px;
  border-radius: 4px;
  text-align: center;
  background: #f7f8fa;
  border: 1px solid #e5e6eb;
  font-size: 0.76rem;
}

.state.err {
  background: #fff4f2;
  border-color: #bedaff;
  color: #165dff;
}

h6 {
  margin: 8px 0 4px;
  color: #1d2129;
  font-size: 0.82rem;
  font-weight: 600;
}

@media (max-width: 1180px) {
  .investment-head {
    flex-direction: column;
  }

  .investment-tools {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .investment-kpis {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .match-grid {
    grid-template-columns: 1fr;
  }

  .recovery-kpis,
  .pressure-kpis {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (max-width: 720px) {
  .investment-tools {
    grid-template-columns: 1fr;
  }

  .investment-kpis {
    grid-template-columns: 1fr;
  }

  .recovery-kpis,
  .pressure-kpis {
    grid-template-columns: 1fr;
  }
}
</style>