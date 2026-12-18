<script setup lang="ts">
import { RouterView,useRoute,useRouter } from 'vue-router';
import {watch} from 'vue';
import AppShell from './components/AppShell.vue';
import {sessionState,refreshSession} from './session';
const route=useRoute(),router=useRouter();
watch(sessionState,(v)=>{if(v==='guest' && route.matched.length && route.name!=='login')void router.replace({name:'login',query:{next:route.fullPath}});});
async function retry(){await refreshSession();if(sessionState.value==='guest' && route.name!=='login')await router.replace({name:'login',query:{next:route.fullPath}});}
</script>
<template>
  <main v-if="sessionState==='offline'" class="session-message" role="alert"><p>暂时无法连接资金工作台</p><button type="button" @click="retry">重试</button></main>
  <RouterView v-else-if="route.name==='login'" />
  <AppShell v-else-if="sessionState==='member' && route.matched.length"><RouterView /></AppShell>
  <main v-else class="session-message" role="status">正在确认登录状态…</main>
</template>
<style scoped>.session-message{min-height:100dvh;display:grid;align-content:center;justify-items:center;gap:12px;color:#495a72}</style>
