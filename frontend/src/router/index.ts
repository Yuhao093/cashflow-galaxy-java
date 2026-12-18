import { createRouter, createWebHistory } from 'vue-router';

import { refreshSession, sessionState } from '../session';
import LoginView from '../views/LoginView.vue';
import {resolvePage} from '../data/pageIdentity';
import DashboardView from '../views/DashboardView.vue';
import FactKnowledgeView from '../views/FactKnowledgeView.vue';
import CashPanoramaView from '../views/CashPanoramaView.vue';
import MonitoringTraceView from '../views/MonitoringTraceView.vue';
import ArApOptimizeView from '../views/ArApOptimizeView.vue';
import StrategyRiskView from '../views/StrategyRiskView.vue';

const router = createRouter({
  history: createWebHistory(),
  routes: [
    { path: '/', redirect: '/dashboard' },
    { path:'/login', name:'login', component: LoginView },
    { path: '/dashboard', name: 'dashboard', component: DashboardView },
    { path: '/fact-knowledge', name: 'factKnowledge', component: FactKnowledgeView },
    { path: '/cash-panorama', name: 'cashPanorama', component: CashPanoramaView },
    { path: '/monitoring-trace', name: 'monitoringTrace', component: MonitoringTraceView },
    { path: '/arap-optimize', name: 'arapOptimize', component: ArApOptimizeView },
    { path: '/strategy-risk', name: 'strategyRisk', component: StrategyRiskView }
  ]
});

router.beforeEach(async to=>{
  if(sessionState.value==='loading')await refreshSession();
  if(sessionState.value==='offline')return true;
  if(to.name==='login')return sessionState.value==='member'?{name:'dashboard'}:true;
  if(sessionState.value!=='member')return {name:'login',query:{next:to.fullPath},replace:true};
  const page=resolvePage(to.path,to.query);
  if(!page)return {name:'dashboard',replace:true};
  if(page.third && (to.query.s!==page.second || to.query.t!==page.third)) return {path:page.path,query:{...to.query,s:page.second,t:page.third},hash:to.hash,replace:true};
  return true;
});
export default router;
