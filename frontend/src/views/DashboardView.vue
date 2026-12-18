<script setup lang="ts">
import { onMounted,onBeforeUnmount,ref } from 'vue';
import { RouterLink } from 'vue-router';
import { moduleConfigs } from '../data/featureMap';
const metrics=ref<{inflow:number;outflow:number;balance:number;account_count:number}|null>(null);
const phase=ref<'loading'|'ready'|'error'>('loading');
const ac=new AbortController();
async function refresh(){
  phase.value='loading';
  try { const res=await fetch(`${import.meta.env.VITE_API_BASE ?? ''}/api/v1/galaxy/summary`,{signal:ac.signal}); const body=await res.json(); if(!res.ok||body.code!==0||!body.data)throw Error(); metrics.value=body.data;phase.value='ready'; }
  catch {if(!ac.signal.aborted) phase.value='error';}
}
const amount=(n:number)=>n.toLocaleString('zh-CN',{minimumFractionDigits:2,maximumFractionDigits:2});
onMounted(refresh);onBeforeUnmount(()=>ac.abort());
</script>
<template>
<section class="work-home">
  <header><h2>资金工作台</h2><p>本地演示库 · 全部账户 · 全时段</p></header>
  <div v-if="phase==='error'" role="alert">暂时无法读取资金汇总。<button type="button" @click="refresh">重新加载</button></div>
  <div v-else-if="phase==='loading'" role="status">正在读取资金汇总…</div>
  <div v-else-if="metrics" class="home-strip"><div><span>累计流入（元）</span><strong>{{amount(metrics.inflow)}}</strong></div><div><span>累计流出（元）</span><strong>{{amount(metrics.outflow)}}</strong></div><div><span>账户余额（元）</span><strong>{{amount(metrics.balance)}}</strong></div><div><span>有流水的账户</span><strong>{{metrics.account_count}}</strong></div></div>
  <h3>业务入口</h3><div class="home-areas"><article v-for="m in moduleConfigs" :key="m.id"><h4>{{m.title}}</h4><p>{{m.subtitle}}</p><div><template v-for="g in m.secondNavs" :key="g.title"><RouterLink v-for="p in g.pages" :key="p.title" :to="{path:m.route,query:{s:g.title,t:p.title}}">{{p.title}}</RouterLink></template></div></article></div>
</section>
</template>
<style scoped>
.work-home{color:var(--cf-ink);display:grid;gap:16px;}.work-home :is(h2,h3,h4,p){margin:0}.work-home h2{font-size:24px;letter-spacing:-.03em}.work-home p,.home-strip span{font-size:13px;color:var(--cf-muted);margin:5px 0}.home-strip,.home-areas{display:grid;gap:12px;grid-template-columns:repeat(auto-fit,minmax(min(190px,100%),1fr))}.home-strip>div,.home-areas article{padding:16px 18px;border:1px solid var(--cf-line);border-radius:10px;background:var(--cf-surface)}.home-strip>div{background:var(--cf-mist)}.home-strip>div:nth-child(2){background:var(--cf-mint)}.home-strip>div:nth-child(3){background:var(--cf-iris)}.home-strip strong{display:block;font-size:clamp(19px,1.7vw,25px);font-weight:600;margin-top:6px}.home-areas{grid-template-columns:repeat(auto-fit,minmax(min(310px,100%),1fr))}.home-areas article>div{display:flex;flex-wrap:wrap;gap:4px 14px;margin-top:10px}.home-areas a{font-size:13px;line-height:2;color:#305fa9}.work-home h3{font-size:16px}.home-areas h4{font-size:15px}
</style>
