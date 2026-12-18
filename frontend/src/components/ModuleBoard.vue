<script setup lang="ts">
import { computed, type Component } from 'vue';
import {resolvePage} from '../data/pageIdentity';
import { useRoute } from 'vue-router';
import type { ModuleConfig } from '../data/featureMap';
import CashflowGalaxyOverview from './CashflowGalaxyOverview.vue';
import CashflowTrendAnalysis from './CashflowTrendAnalysis.vue';
import SmsDataProcessingPanel from './SmsDataProcessingPanel.vue';
import ContractDataManagementPanel from './ContractDataManagementPanel.vue';
import ContractAssociationMonitorPanel from './ContractAssociationMonitorPanel.vue';
import ReceivableDynamicManagementPanel from './ReceivableDynamicManagementPanel.vue';
import ReceivableUncollectedAlertPanel from './ReceivableUncollectedAlertPanel.vue';
import PayableDynamicManagementPanel from './PayableDynamicManagementPanel.vue';
import PayablePriorityRuleConfigPanel from './PayablePriorityRuleConfigPanel.vue';
import PayablePlanManagementPanel from './PayablePlanManagementPanel.vue';
import CashDispatchDecisionSupportPanel from './CashDispatchDecisionSupportPanel.vue';
import IdleFundsManagementPanel from './IdleFundsManagementPanel.vue';
import InvestmentProjectAssessmentPanel from './InvestmentProjectAssessmentPanel.vue';
import InvestmentRiskWarningPanel from './InvestmentRiskWarningPanel.vue';

const props = defineProps<{ config: ModuleConfig }>();
const route = useRoute();

const page=computed(()=>resolvePage(route.path,route.query));
const activeSecond=computed(()=>page.value?.second ?? '');
const activeThird=computed(()=>page.value?.third ?? '');
const secondNav=computed(()=>props.config.secondNavs.find(g=>g.title===activeSecond.value));
const thirdPage = computed(() =>
  secondNav.value?.pages.find((item) => item.title === activeThird.value)
);

const panelMap: Record<string, Component> = {
  'cash-panorama::现金流全景图': CashflowGalaxyOverview,
  'cash-panorama::现金变化趋势分析': CashflowTrendAnalysis,
  'cash-panorama::短信数据处理': SmsDataProcessingPanel,
  'fact-knowledge::合同数据管理': ContractDataManagementPanel,
  'monitoring-trace::合同关联监测': ContractAssociationMonitorPanel,
  'arap-optimize::应收动态管理': ReceivableDynamicManagementPanel,
  'arap-optimize::应收未收预警': ReceivableUncollectedAlertPanel,
  'arap-optimize::应付款动态管理': PayableDynamicManagementPanel,
  'arap-optimize::应付款优先级规则配置': PayablePriorityRuleConfigPanel,
  'arap-optimize::应付计划管理': PayablePlanManagementPanel,
  'arap-optimize::资金调度决策支持': CashDispatchDecisionSupportPanel,
  'arap-optimize::闲置资金管理': IdleFundsManagementPanel,
  'strategy-risk::投资项目现金流评估': InvestmentProjectAssessmentPanel,
  'strategy-risk::投资风险预警': InvestmentRiskWarningPanel
};

const activePanel = computed<Component | null>(() => {
  const title = activeThird.value;
  return panelMap[`${props.config.id}::${title}`] ?? null;
});
</script>

<template>
  <section class="module-page">
    <component :is="activePanel" v-if="activePanel" />

    <article v-else-if="thirdPage" class="module-fallback-card">
      <p class="fallback-eyebrow">{{ activeSecond }}</p>
      <h3>{{ activeThird }}</h3>
      <p>{{ thirdPage.intro }}</p>
      <ul>
        <li v-for="item in thirdPage.items" :key="item">{{ item }}</li>
      </ul>
    </article>
  </section>
</template>

<style scoped>
.module-page {
  min-width: 0;
}

.module-fallback-card {
  background: #fff;
  border: 1px solid #e5e6eb;
  border-radius: 8px;
  padding: 24px;
  box-shadow: 0 1px 2px rgba(29, 33, 41, 0.04);
}

.fallback-eyebrow {
  margin: 0 0 8px;
  color: #86909c;
  font-size: 12px;
}

.module-fallback-card h3 {
  margin: 0 0 12px;
  color: #1d2129;
  font-size: 18px;
}

.module-fallback-card p {
  margin: 0 0 16px;
  color: #4e5969;
  line-height: 1.7;
}

.module-fallback-card ul {
  margin: 0;
  padding-left: 20px;
  color: #4e5969;
  line-height: 1.9;
}
</style>
