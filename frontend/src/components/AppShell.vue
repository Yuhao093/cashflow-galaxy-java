<script setup lang="ts">
import { computed, nextTick, ref, watch } from 'vue';
import { RouterLink, useRoute, useRouter } from 'vue-router';
import {resolvePage} from '../data/pageIdentity';
import {signOut,user} from '../session';
import { moduleConfigs } from '../data/featureMap';

const route = useRoute();
const router = useRouter();

type OpenTab = NonNullable<ReturnType<typeof resolvePage>> & {fullPath:string};
const home:OpenTab={...resolvePage('/dashboard',{})!,fullPath:'/dashboard'};
const openTabs=ref<OpenTab[]>([home]);
const menuOpen=ref(false),signingOut=ref(false),logoutError=ref('');
const tabsRegion=ref<HTMLElement|null>(null);
async function leave(){if(signingOut.value)return; signingOut.value=true;logoutError.value='';try{await signOut();}catch{logoutError.value='退出未完成，请重试';}finally{signingOut.value=false;}}
type SecondDisplay = {
  title: string;
  pages: { title: string }[];
};

type ModuleDisplay = {
  id: string;
  title: string;
  route: string;
  secondNavs: SecondDisplay[];
};

const openModules = ref<Record<string, boolean>>({});
const openSeconds = ref<Record<string, boolean>>({});

const moduleDisplayOrder: Record<string, number> = {
  'cash-panorama': 0,
  'fact-knowledge': 1,
  'monitoring-trace': 2,
  'arap-optimize': 3,
  'strategy-risk': 4
};

const keyOfSecond = (moduleId: string, secondTitle: string): string => `${moduleId}::${secondTitle}`;

const firstPageQuery = (moduleId: string): { s: string; t: string } | undefined => {
  const module = moduleConfigs.find((item) => item.id === moduleId);
  const second = module?.secondNavs[0];
  const third = second?.pages[0];
  if (!second || !third) return undefined;
  return { s: second.title, t: third.title };
};

const directPageOf = (module: ModuleDisplay): { second: string; title: string } | null => {
  if (module.secondNavs.length !== 1 || module.secondNavs[0].pages.length !== 1) return null;
  return {
    second: module.secondNavs[0].title,
    title: module.secondNavs[0].pages[0].title
  };
};

const stripOrderPrefix = (text: string): string => {
  return text.replace(/^\s*[0-9一二三四五六七八九十]+\s*[、.．)）-]?\s*/, '');
};

const displayModules = computed<ModuleDisplay[]>(() => {
  return moduleConfigs
    .slice()
    .sort((a, b) => (moduleDisplayOrder[a.id] ?? 99) - (moduleDisplayOrder[b.id] ?? 99))
    .map((m) => ({
      id: m.id,
      title: m.title,
      route: m.route,
      secondNavs: m.secondNavs.map((s) => ({
        title: s.title,
        pages: s.pages.map((p) => ({ title: p.title }))
      }))
    }));
});

const isThirdActive = (moduleRoute: string, secondTitle: string, thirdTitle: string): boolean => {
  return route.path === moduleRoute && route.query.s === secondTitle && route.query.t === thirdTitle;
};

const isSecondActive = (moduleRoute: string, secondTitle: string): boolean => {
  return route.path === moduleRoute && route.query.s === secondTitle;
};

const isModuleActive = (moduleRoute: string): boolean => route.path === moduleRoute;

const isModuleOpen = (moduleId: string, moduleRoute: string): boolean => {
  return !!openModules.value[moduleId];
};

const isSecondOpen = (moduleId: string, secondTitle: string, moduleRoute: string): boolean => {
  const key = keyOfSecond(moduleId, secondTitle);
  return !!openSeconds.value[key];
};

const toggleModuleOpen = (moduleId: string): void => {
  openModules.value[moduleId] = !openModules.value[moduleId];
};

const onModuleNavigate = (moduleId: string, moduleRoute: string): void => {
  const currentOpen = !!openModules.value[moduleId];
  if (route.path === moduleRoute) {
    openModules.value[moduleId] = !currentOpen;
    return;
  }

  router.push({ path: moduleRoute, query: firstPageQuery(moduleId) });
  openModules.value[moduleId] = true;
};

const onSecondClick = (moduleId: string, moduleRoute: string, secondTitle: string, firstThirdTitle: string): void => {
  const key = keyOfSecond(moduleId, secondTitle);
  const currentlyOpen = !!openSeconds.value[key];
  if (isSecondActive(moduleRoute, secondTitle)) {
    openSeconds.value[key] = !currentlyOpen;
    return;
  }
  openSeconds.value[key] = true;
  router.push({ path: moduleRoute, query: { s: secondTitle, t: firstThirdTitle } });
};

const activePage=computed(()=>resolvePage(route.path,route.query));
const activeTabKey=computed(()=>activePage.value?.key);
function openTab(tab:OpenTab){if(route.fullPath!==tab.fullPath)void router.push(tab.fullPath);}
function closeTab(tab:OpenTab){
  if(tab.key==='home')return;
  const i=openTabs.value.findIndex(t=>t.key===tab.key);if(i<0)return;
  openTabs.value.splice(i,1);
  if(activeTabKey.value===tab.key)openTab(openTabs.value[Math.max(0,i-1)]);
}
watch(()=>route.fullPath,async()=>{
  const p=activePage.value; if(!p)return;
  const row={...p, fullPath:route.fullPath};const old=openTabs.value.find(t=>t.key===p.key);
  if(old)Object.assign(old,row);else openTabs.value.push(row);
  const m=moduleConfigs.find(m=>m.route===p.path);
  if(m){openModules.value[m.id]=true;openSeconds.value[keyOfSecond(m.id,p.second)]=true;}
  menuOpen.value=false;await nextTick(); const bar=tabsRegion.value;const el=bar?.querySelector<HTMLElement>('.top-tab.active');
  if(bar&&el){const r=el.getBoundingClientRect(),b=bar.getBoundingClientRect();if(r.right>b.right)bar.scrollLeft+=r.right-b.right;else if(r.left<b.left)bar.scrollLeft+=r.left-b.left;}
},{immediate:true});
</script>

<template>
  <div class="shell">
    <aside class="sidebar" :class="{ expanded:menuOpen }">
      <div class="brand">
        <div class="brand-mark">
          <span class="brand-text">CF</span>
        </div>
        <div>
          <h1>CashFlow Galaxy</h1>
          <p>资金管理平台</p>
        </div>
      </div>

      <button class="small-menu-toggle" type="button" aria-controls="business-nav" :aria-expanded="menuOpen" @click="menuOpen=!menuOpen">{{menuOpen?'收起菜单':'业务菜单'}}</button>
      <nav class="nav-root" id="business-nav" aria-label="业务导航">
        <RouterLink to="/dashboard" class="nav-link nav-home" :class="{ active: route.path === '/dashboard' }">
          <span class="nav-label" title="总览">总览</span>
        </RouterLink>

        <div
          v-for="module in displayModules"
          :key="module.id"
          class="nav-group"
          :class="{ active: isModuleActive(module.route) }"
        >
          <RouterLink
            v-if="directPageOf(module)"
            :to="{ path: module.route, query: { s: directPageOf(module)!.second, t: directPageOf(module)!.title } }"
            class="nav-link nav-level-1 nav-direct-link"
            :class="{ active: isThirdActive(module.route, directPageOf(module)!.second, directPageOf(module)!.title) }"
            :title="module.title"
          >
            <span class="nav-label">{{ module.title }}</span>
          </RouterLink>

          <template v-else>
            <button
              type="button"
              class="nav-link nav-level-1 nav-level-1-btn"
              :class="{ active: isModuleActive(module.route), semi: isModuleOpen(module.id, module.route) && !isModuleActive(module.route) }"
              @click="onModuleNavigate(module.id, module.route)"
            >
              <span class="nav-label" :title="module.title">{{ module.title }}</span>
              <svg
                class="nav-chevron"
                :class="{ open: isModuleOpen(module.id, module.route) }"
                viewBox="0 0 12 12"
                aria-hidden="true"
                @click.stop="toggleModuleOpen(module.id)"
              >
                <path d="M4.5 2.5 8 6l-3.5 3.5" fill="none" stroke="currentColor" stroke-width="1.4" stroke-linecap="round" stroke-linejoin="round" />
              </svg>
            </button>

            <div
              v-if="isModuleOpen(module.id, module.route)"
              class="nav-level-2-wrap"
            >
              <div v-for="second in module.secondNavs" :key="`${module.id}_${second.title}`" class="nav-level-2-block">
                <button
                  type="button"
                  class="second-toggle"
                  :class="{ active: isSecondActive(module.route, second.title) }"
                  @click="onSecondClick(module.id, module.route, second.title, second.pages[0]?.title || '')"
                >
                  <span class="nav-level-2-title">{{ stripOrderPrefix(second.title) }}</span>
                  <svg
                    class="toggle-indicator"
                    :class="{ open: isSecondOpen(module.id, second.title, module.route) }"
                    viewBox="0 0 12 12"
                    aria-hidden="true"
                  >
                    <path d="M4.5 2.5 8 6l-3.5 3.5" fill="none" stroke="currentColor" stroke-width="1.4" stroke-linecap="round" stroke-linejoin="round" />
                  </svg>
                </button>

                <div v-if="isSecondOpen(module.id, second.title, module.route)" class="nav-level-3-list">
                  <RouterLink
                    v-for="page in second.pages"
                    :key="`${second.title}_${page.title}`"
                    :to="{ path: module.route, query: { s: second.title, t: page.title } }"
                    class="nav-link nav-level-3"
                    :class="{ active: isThirdActive(module.route, second.title, page.title) }"
                  >
                    <span class="nav-page-title">{{ page.title }}</span>
                  </RouterLink>
                </div>
              </div>
            </div>
          </template>
        </div>
      </nav>
    </aside>

    <main class="content">
      <header class="workspace-bar">
        <nav ref="tabsRegion" class="workspace-tabs" aria-label="已打开的页面">
          <div v-for="tab in openTabs" :key="tab.key" class="top-tab" :class="{active:activeTabKey===tab.key}">
            <button class="tab-go" type="button" :aria-current="activeTabKey===tab.key?'page':undefined" @click="openTab(tab)">{{tab.label}}</button>
            <button v-if="tab.key!=='home'" class="top-tab-close" type="button" :aria-label="`关闭${tab.label}`" @click="closeTab(tab)">×</button>
          </div>
        </nav>
        <div class="workspace-user"><span class="user-monogram" aria-hidden="true">A</span><span class="account-name">{{user}}</span>
          <button type="button" @click="leave" :disabled="signingOut">{{signingOut?'退出中…':'退出登录'}}</button>
        </div>
      </header>
      <p v-if="logoutError" class="login-error" role="alert">{{logoutError}}</p>
      <div class="content-body">
        <slot />
      </div>
    </main>
  </div>
</template>
