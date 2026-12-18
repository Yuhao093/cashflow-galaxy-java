<script setup lang="ts">
import {ref,onMounted} from 'vue';
import {useRouter,useRoute} from 'vue-router';
import {signIn} from '../session';
const username=ref(''),password=ref(''),visible=ref(false),busy=ref(false),error=ref('');
const router=useRouter(),route=useRoute();const accountInput=ref<HTMLInputElement|null>(null);
onMounted(()=>accountInput.value?.focus());
async function submit(){if(busy.value)return;error.value='';busy.value=true;
 try{await signIn(username.value.trim(),password.value);password.value='';const dest=typeof route.query.next==='string'?route.query.next:''; const resolved=dest.startsWith('/')&&!dest.startsWith('//')?router.resolve(dest):null;
 await router.replace(resolved?.matched.length && resolved.name!=='login'?resolved.fullPath:'/dashboard');}
 catch(e){error.value=e instanceof TypeError?'暂时无法连接，请稍后重试':e instanceof Error?e.message:'登录失败，请重试';}
 finally{busy.value=false;}
}
</script>
<template><main class="login-page"><section class="login-card" aria-labelledby="login-title">
  <div class="login-brand"><span aria-hidden="true">CF</span> CashFlow Galaxy</div>
  <h1 id="login-title">登录资金工作台</h1><p class="login-intro">使用管理员账号登录，继续查看资金与合同数据。</p>
  <form @submit.prevent="submit"><label for="login-account">账号</label><input ref="accountInput" id="login-account" v-model="username" required name="username" autocomplete="username" autocapitalize="none" spellcheck="false" maxlength="128" placeholder="输入账号" />
    <label for="login-pass">密码</label><div class="password-field"><input id="login-pass" v-model="password" required :type="visible?'text':'password'" autocomplete="current-password" name="password" maxlength="256" placeholder="输入密码" /><button type="button" :aria-pressed="visible" @click="visible=!visible">{{visible?'隐藏':'显示'}}</button></div>
    <p v-if="error" role="alert" class="login-error">{{error}}</p><button class="login-submit" type="submit" :disabled="busy">{{busy?'正在登录…':'登录'}}</button>
  </form>
</section></main></template>
<style scoped>
.login-page{min-height:100dvh;background:#f2f5f9;display:grid;place-items:center;padding:24px;color:#223248;box-sizing:border-box}.login-card{width:min(100%,408px);padding:34px;box-sizing:border-box;border:1px solid #dce3ed;border-radius:16px;background:white;box-shadow:0 8px 30px rgb(41 64 99 / .06)}.login-brand{display:flex;align-items:center;gap:10px;color:#3c557a;font:600 14px/1.3 system-ui}.login-brand span{display:grid;place-items:center;border-radius:8px;background:#e7effa;color:#355d97;width:32px;height:32px}.login-card h1{font-size:25px;letter-spacing:-.025em;margin:26px 0 6px}.login-intro{font-size:13px;color:#58687e;line-height:1.6;margin:0 0 24px}.login-card form{display:grid;gap:8px}.login-card label{font-size:13px;font-weight:550}.login-card label:not(:first-child){margin-top:7px}.login-card input,.password-field{width:100%;height:42px;box-sizing:border-box;border:1px solid #c8d2e0;border-radius:7px;font:inherit;font-size:14px;background:white}.login-card input{min-width:0;padding:0 12px}.password-field{display:flex;align-items:center}.password-field input{border:0;flex:1;height:100%}.password-field button{align-self:stretch;padding:0 11px;border:0;border-radius:6px;background:transparent;color:#405d86;cursor:pointer}.login-card input:focus-visible,.password-field:focus-within{outline:2px solid #789ce0;outline-offset:1px}.password-field input:focus-visible{outline:0}.login-submit{margin-top:14px;height:42px;border:0;border-radius:7px;background:#285fcc;color:white;cursor:pointer;font:600 14px system-ui}.login-submit:hover{background:#214fae}.login-submit:disabled{opacity:.65}.login-error{margin:4px 0;color:#a23f35;font-size:13px}.login-card button:focus-visible{outline:2px solid #436caa;outline-offset:2px}@media(max-width:460px){.login-card{padding:24px}}
</style>
