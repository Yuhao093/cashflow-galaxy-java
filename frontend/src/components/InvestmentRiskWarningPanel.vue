<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';

type ForecastWeek = {
  week_index: number;
  label: string;
  start_date: string;
  end_date: string;
  investment_inflow: number;
  operational_outflow: number;
  net_flow: number;
  projected_balance: number;
  gap: number;
  pressure_level: string;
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
};

type Assessment = {
  summary?: {
    total_investment_scale?: number;
    active_investment_count?: number;
    total_available_funds?: number;
    funding_gap?: number;
    scale_match_ratio?: number;
    scale_status?: string;
  };
  scale_analysis?: {
    investment_projects?: InvestmentProject[];
    match_assessment?: { status?: string; recommendation?: string };
  };
  recovery_analysis?: {
    avg_recovery_period_years?: number;
    estimated_irr?: number;
    weighted_recovery_date?: string;
  };
  cash_flow_pressure?: {
    horizon_weeks?: number;
    opening_balance?: number;
    reserve_need_weekly?: number;
    max_pressure_gap?: number;
    pressure_weeks?: number;
    forecast_weeks?: ForecastWeek[];
  };
};

const apiBase = (import.meta.env.VITE_API_BASE ?? '').replace(/\/$/, '');
const loading = ref(false);
const errorText = ref('');
const horizonWeeks = ref(12);
const dailyRequirement = ref(300000);
const reserveRatio = ref(0.3);
const data = ref<Assessment>({});

const summary = computed(() => data.value.summary ?? {});
const pressure = computed(() => data.value.cash_flow_pressure ?? {});
const projects = computed(() => data.value.scale_analysis?.investment_projects ?? []);
const weeks = computed(() => pressure.value.forecast_weeks ?? []);

const negativeWeeks = computed(() => weeks.value.filter((item) => Number(item.net_flow || 0) < 0).length);
const highPressureWeeks = computed(() => weeks.value.filter((item) => String(item.pressure_level || '').toLowerCase() === 'high').length);
const recoveryDueProjects = computed(() => projects.value.filter((item) => Number(item.days_to_recovery || 0) < 0).length);

type RiskSignal = {
  level: 'high' | 'medium' | 'low';
  title: string;
  detail: string;
};

const signals = computed<RiskSignal[]>(() => {
  const list: RiskSignal[] = [];
  const gap = Number(summary.value.funding_gap || 0);
  const maxGap = Number(pressure.value.max_pressure_gap || 0);
  const pressureWeekCount = Number(pressure.value.pressure_weeks || 0);

  if (gap > 0 || maxGap > 0) {
    list.push({
      level: 'high',
      title: '存在资金缺口',
      detail: `评估窗口内最大压力缺口为${money(Math.max(gap, maxGap))}，需要提前安排回款、调拨或融资。`
    });
  }

  if (pressureWeekCount > 0) {
    list.push({
      level: pressureWeekCount >= Math.max(4, Number(horizonWeeks.value || 12) / 2) ? 'high' : 'medium',
      title: '现金流承压周集中',
      detail: `未来${horizonWeeks.value}周中有${pressureWeekCount}周低于安全资金要求，其中高压力周${highPressureWeeks.value}周。`
    });
  }

  if (negativeWeeks.value > 0) {
    list.push({
      level: 'medium',
      title: '阶段性净流出',
      detail: `预测中有${negativeWeeks.value}周经营支出与投资流出大于回款流入，应优先匹配应付款计划。`
    });
  }

  if (recoveryDueProjects.value > 0) {
    list.push({
      level: 'medium',
      title: '投资回款日期偏离',
      detail: `${recoveryDueProjects.value}个项目的预计回收日期已早于当前日期，需要核对回款计划和合同状态。`
    });
  }

  if (!list.length) {
    list.push({
      level: 'low',
      title: '未发现显著投资现金流风险',
      detail: data.value.scale_analysis?.match_assessment?.recommendation || '当前可用资金能够覆盖预测期内的保底资金需求。'
    });
  }

  return list;
});

function money(value: number | string | null | undefined): string {
  const n = Number(value || 0);
  return `¥${n.toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`;
}

function formatDate(value?: string): string {
  const text = String(value || '').trim();
  return text ? text.slice(0, 10) : '-';
}

function pressureText(level: string): string {
  const key = String(level || '').toLowerCase();
  if (key === 'high') return '高';
  if (key === 'medium') return '关注';
  return '平稳';
}

function projectRecoveryStatus(days: number): { text: string; className: string } {
  const value = Number(days || 0);
  if (value < 0) return { text: '待核对回款', className: 'danger' };
  if (value <= 7) return { text: '临近回收', className: 'warning' };
  return { text: '回收期中', className: 'success' };
}

const loadRisk = async (): Promise<void> => {
  loading.value = true;
  errorText.value = '';
  try {
    const query = new URLSearchParams({
      horizon_weeks: String(Number(horizonWeeks.value || 12)),
      daily_requirement: String(Number(dailyRequirement.value || 0)),
      min_reserve_ratio: String(Number(reserveRatio.value || 0))
    });
    const response = await fetch(`${apiBase}/api/v1/contracts/investment/project-assessment?${query.toString()}`, {
      credentials: 'include'
    });
    const payload = await response.json().catch(() => ({}));
    if (!response.ok || payload?.code !== 0) {
      throw new Error(String(payload?.message || payload?.detail || `请求失败(${response.status})`));
    }
    data.value = (payload.data || {}) as Assessment;
  } catch (error) {
    errorText.value = error instanceof Error ? error.message : '投资风险数据加载失败';
    data.value = {};
  } finally {
    loading.value = false;
  }
};

onMounted(loadRisk);
</script>

<template>
  <section class="risk-panel">
    <header class="risk-head">
      <div>
        <p class="risk-eyebrow">投资活动风险</p>
        <h4>投资风险预警</h4>
        <p class="risk-desc">基于合同回款、经营支出、保底资金和未来现金流压力生成风险信号。</p>
      </div>
      <div class="risk-filters">
        <label>
          <span>预测窗口(周)</span>
          <input v-model.number="horizonWeeks" type="number" min="4" max="24" />
        </label>
        <label>
          <span>日资金需求</span>
          <input v-model.number="dailyRequirement" type="number" min="0" step="10000" />
        </label>
        <label>
          <span>保底比例</span>
          <input v-model.number="reserveRatio" type="number" min="0" max="1" step="0.1" />
        </label>
        <button type="button" class="risk-btn primary" :disabled="loading" @click="loadRisk">
          {{ loading ? '评估中...' : '刷新评估' }}
        </button>
      </div>
    </header>

    <div v-if="errorText" class="risk-error">{{ errorText }}</div>

    <template v-else>
      <section class="risk-kpis">
        <article class="risk-kpi">
          <span>可用资金</span>
          <strong>{{ money(summary.total_available_funds) }}</strong>
        </article>
        <article class="risk-kpi">
          <span>投资规模</span>
          <strong>{{ money(summary.total_investment_scale) }}</strong>
        </article>
        <article class="risk-kpi">
          <span>最大压力缺口</span>
          <strong :class="{ danger: Number(pressure.max_pressure_gap || 0) > 0 }">
            {{ money(pressure.max_pressure_gap) }}
          </strong>
        </article>
        <article class="risk-kpi">
          <span>压力周数</span>
          <strong>{{ pressure.pressure_weeks ?? 0 }}</strong>
        </article>
        <article class="risk-kpi">
          <span>净流出周数</span>
          <strong :class="{ warning: negativeWeeks > 0 }">{{ negativeWeeks }}</strong>
        </article>
        <article class="risk-kpi">
          <span>回款偏离项目</span>
          <strong :class="{ warning: recoveryDueProjects > 0 }">{{ recoveryDueProjects }}</strong>
        </article>
      </section>

      <section class="risk-grid">
        <article class="risk-card">
          <div class="card-head">
            <h5>风险信号</h5>
            <span>{{ signals.length }}项</span>
          </div>
          <div class="signal-list">
            <div v-for="signal in signals" :key="signal.title" class="signal-item" :class="signal.level">
              <span class="signal-dot" />
              <div>
                <h6>{{ signal.title }}</h6>
                <p>{{ signal.detail }}</p>
              </div>
            </div>
          </div>
        </article>

        <article class="risk-card">
          <div class="card-head">
            <h5>现金流压力预测</h5>
            <span>{{ pressure.horizon_weeks ?? horizonWeeks }}周</span>
          </div>
          <div class="table-wrap">
            <table>
              <thead>
                <tr>
                  <th>周次</th>
                  <th>预测余额</th>
                  <th>净流量</th>
                  <th>缺口</th>
                  <th>等级</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="week in weeks.slice(0, 8)" :key="week.week_index">
                  <td>{{ week.label || `第${week.week_index}周` }}</td>
                  <td>{{ money(week.projected_balance) }}</td>
                  <td :class="Number(week.net_flow || 0) < 0 ? 'text-danger' : 'text-primary'">
                    {{ money(week.net_flow) }}
                  </td>
                  <td :class="Number(week.gap || 0) > 0 ? 'text-danger' : ''">{{ money(week.gap) }}</td>
                  <td>
                    <span class="status-tag" :class="week.pressure_level">{{ pressureText(week.pressure_level) }}</span>
                  </td>
                </tr>
                <tr v-if="!weeks.length">
                  <td colspan="5" class="empty-cell">暂无预测数据</td>
                </tr>
              </tbody>
            </table>
          </div>
        </article>
      </section>

      <section class="risk-card">
        <div class="card-head">
          <h5>投资项目回款跟踪</h5>
          <span>{{ projects.length }}个项目</span>
        </div>
        <div class="table-wrap">
          <table>
            <thead>
              <tr>
                <th>项目名称</th>
                <th>投资金额</th>
                <th>预计回收日</th>
                <th>回收期</th>
                <th>回款状态</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="project in projects" :key="project.contract_id">
                <td>{{ project.project_name || '-' }}</td>
                <td>{{ money(project.investment_amount) }}</td>
                <td>{{ formatDate(project.expected_recovery_date) }}</td>
                <td>{{ Number(project.recovery_period_years || 0).toFixed(2) }}年</td>
                <td>
                  <span class="status-tag" :class="projectRecoveryStatus(project.days_to_recovery).className">
                    {{ projectRecoveryStatus(project.days_to_recovery).text }}
                  </span>
                </td>
              </tr>
              <tr v-if="!projects.length">
                <td colspan="5" class="empty-cell">暂无投资项目数据</td>
              </tr>
            </tbody>
          </table>
        </div>
      </section>
    </template>
  </section>
</template>

<style scoped>
.risk-panel {
  min-width: 0;
}

.risk-head {
  display: flex;
  justify-content: space-between;
  gap: 18px;
  align-items: flex-start;
  margin-bottom: 14px;
}

.risk-eyebrow {
  margin: 0 0 4px;
  color: #86909c;
  font-size: 12px;
}

.risk-head h4 {
  margin: 0;
  color: #1d2129;
  font-size: 18px;
  font-weight: 600;
}

.risk-desc {
  margin: 6px 0 0;
  color: #4e5969;
  font-size: 13px;
  line-height: 1.6;
}

.risk-filters {
  display: grid;
  grid-template-columns: repeat(3, minmax(120px, 150px)) auto;
  gap: 10px;
  align-items: end;
}

.risk-filters label {
  display: grid;
  gap: 5px;
  color: #4e5969;
  font-size: 12px;
}

.risk-filters input {
  width: 100%;
  height: 32px;
  padding: 0 10px;
  border: 1px solid #c9cdd4;
  border-radius: 6px;
  background: #fff;
  color: #1d2129;
}

.risk-btn {
  height: 32px;
  padding: 0 14px;
  border: 1px solid #c9cdd4;
  border-radius: 6px;
  background: #fff;
  color: #4e5969;
  cursor: pointer;
}

.risk-btn.primary {
  border-color: #165dff;
  background: #165dff;
  color: #fff;
}

.risk-btn:disabled {
  cursor: not-allowed;
  opacity: 0.6;
}

.risk-error {
  padding: 12px 14px;
  border: 1px solid #fbaca3;
  border-radius: 8px;
  background: #fff7f6;
  color: #cb2634;
  font-size: 13px;
}

.risk-kpis {
  display: grid;
  grid-template-columns: repeat(6, minmax(0, 1fr));
  gap: 10px;
  margin-bottom: 14px;
}

.risk-kpi {
  padding: 12px;
  border: 1px solid #e5e6eb;
  border-radius: 8px;
  background: #f7f8fa;
}

.risk-kpi span {
  display: block;
  color: #86909c;
  font-size: 12px;
}

.risk-kpi strong {
  display: block;
  margin-top: 8px;
  color: #1d2129;
  font-size: 17px;
  line-height: 1.3;
}

.risk-kpi strong.danger,
.text-danger {
  color: #f53f3f;
}

.risk-kpi strong.warning {
  color: #ff7d00;
}

.text-primary {
  color: #165dff;
}

.risk-grid {
  display: grid;
  grid-template-columns: minmax(320px, 0.85fr) minmax(0, 1.35fr);
  gap: 14px;
  margin-bottom: 14px;
}

.risk-card {
  padding: 16px;
  border: 1px solid #e5e6eb;
  border-radius: 8px;
  background: #fff;
}

.card-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 12px;
}

.card-head h5 {
  margin: 0;
  color: #1d2129;
  font-size: 14px;
  font-weight: 600;
}

.card-head span {
  color: #86909c;
  font-size: 12px;
}

.signal-list {
  display: grid;
  gap: 10px;
}

.signal-item {
  display: flex;
  gap: 10px;
  padding: 12px;
  border: 1px solid #e5e6eb;
  border-radius: 8px;
  background: #f7f8fa;
}

.signal-item.high {
  border-color: #fbaca3;
  background: #fff7f6;
}

.signal-item.medium {
  border-color: #ffcf8b;
  background: #fff7e8;
}

.signal-item.low {
  border-color: #aff0b5;
  background: #f6ffed;
}

.signal-dot {
  width: 8px;
  height: 8px;
  margin-top: 6px;
  border-radius: 50%;
  background: #86909c;
  flex: 0 0 8px;
}

.signal-item.high .signal-dot {
  background: #f53f3f;
}

.signal-item.medium .signal-dot {
  background: #ff7d00;
}

.signal-item.low .signal-dot {
  background: #00b42a;
}

.signal-item h6 {
  margin: 0 0 4px;
  color: #1d2129;
  font-size: 13px;
  font-weight: 600;
}

.signal-item p {
  margin: 0;
  color: #4e5969;
  font-size: 12px;
  line-height: 1.6;
}

.table-wrap {
  overflow-x: auto;
  border: 1px solid #e5e6eb;
  border-radius: 8px;
}

table {
  width: 100%;
  border-collapse: collapse;
  font-size: 12px;
}

th,
td {
  padding: 10px 12px;
  border-bottom: 1px solid #e5e6eb;
  text-align: left;
  white-space: nowrap;
}

th {
  background: #f7f8fa;
  color: #4e5969;
  font-weight: 600;
}

tbody tr:last-child td {
  border-bottom: 0;
}

.empty-cell {
  text-align: center;
  color: #86909c;
  padding: 28px 12px;
}

.status-tag {
  display: inline-flex;
  align-items: center;
  padding: 2px 8px;
  border-radius: 999px;
  background: #f2f3f5;
  color: #4e5969;
  font-size: 12px;
}

.status-tag.high,
.status-tag.danger {
  background: #ffece8;
  color: #cb2634;
}

.status-tag.medium,
.status-tag.warning {
  background: #fff7e8;
  color: #d46b08;
}

.status-tag.low,
.status-tag.success {
  background: #e8ffea;
  color: #009a29;
}

@media (max-width: 1280px) {
  .risk-head {
    flex-direction: column;
  }

  .risk-filters {
    width: 100%;
    grid-template-columns: repeat(3, minmax(0, 1fr)) auto;
  }

  .risk-kpis {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }

  .risk-grid {
    grid-template-columns: 1fr;
  }
}
</style>
