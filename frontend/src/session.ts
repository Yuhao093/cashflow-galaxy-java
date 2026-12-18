import {ref} from 'vue';

export const user = ref('');
export const sessionState = ref<'loading'|'guest'|'member'|'offline'>('loading');
const base = (import.meta.env.VITE_API_BASE ?? '').replace(/\/$/, '');
const origin = new URL(base || location.origin,location.origin).origin;
const nativeFetch = window.fetch.bind(window);
let csrf = '', csrfHeader = 'X-CSRF-TOKEN', epoch = 0;
let refreshing: Promise<void> | undefined;
function guest(){ user.value=''; sessionState.value='guest'; }
export async function refreshSession(){
  if(refreshing) return refreshing;
  const id=epoch;
  refreshing=(async()=>{try {
    const res=await nativeFetch(`${base}/api/v1/auth/session`,{credentials:'include',cache:'no-store',signal:AbortSignal.timeout(9000)});
    if(!res.ok)throw Error(); const s=await res.json(); if(id!==epoch)return;
    if(typeof s.authenticated!=='boolean'||!s.csrf)throw Error();
    csrf=s.csrf;csrfHeader=s.header; user.value=s.authenticated?s.username:'';sessionState.value=s.authenticated?'member':'guest';
  } catch {if(id===epoch){user.value='';sessionState.value='offline';}} finally {refreshing=undefined;}})();
  return refreshing;
}
// Existing panels share one session contract. Never attach tokens to third-party URLs or retry writes.
export function installSessionTransport(){
  window.fetch=async(input,init)=>{
    const url=new URL(input instanceof Request?input.url:String(input),location.href);
    if(url.origin!==origin || !url.pathname.startsWith('/api/'))return nativeFetch(input,init);
    const method=(init?.method || (input instanceof Request?input.method:'GET')).toUpperCase();
    const headers=new Headers(init?.headers ?? (input instanceof Request?input.headers:undefined));
    if(!['GET','HEAD','OPTIONS'].includes(method) && csrf)headers.set(csrfHeader,csrf);
    const id=epoch;const res=await nativeFetch(input,{...init,headers,credentials:'include'});
    if(id===epoch && !url.pathname.startsWith('/api/v1/auth/') && sessionState.value==='member'){
      if(res.status===401){epoch++;guest();void refreshSession();}
      else if(res.status===403)void refreshSession();
    }
    return res;
  };
}
export async function signIn(username:string,password:string){
  await refreshSession();if(sessionState.value==='offline')throw Error('暂时无法连接，请稍后重试');
  const res=await fetch(`${base}/api/v1/auth/login`,{method:'POST',body:new URLSearchParams({username,password})});
  if(!res.ok){if(res.status===403)await refreshSession();throw Error(res.status===401?'账号或密码不正确':res.status===403?'登录页面已过期，请再试一次':'暂时无法登录，请稍后重试');}
  epoch++;await refreshSession(); if(!user.value)throw Error('无法确认登录状态，请刷新后重试');
}
export async function signOut(){
  const res=await fetch(`${base}/api/v1/auth/logout`,{method:'POST'});
  if(!res.ok){await refreshSession();if(user.value)throw Error('未能退出，请重试');return;}
  epoch++;csrf='';guest();await refreshSession();
}
