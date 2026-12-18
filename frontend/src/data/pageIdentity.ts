import {moduleConfigs} from './featureMap';
export function cleanTitle(value:unknown){return typeof value==='string'?value.replace(/^\s*[0-9一二三四五六七八九十]+\s*[、.．)）-]\s*/,'').trim():'';}
/** Page identity comes from the catalog, never from a raw URL or filter value. */
export function resolvePage(path:string,query:Record<string,unknown>){
  if(path==='/dashboard')return {key:'home',path:'/dashboard',second:'',third:'',label:'首页'};
  const m=moduleConfigs.find(m=>m.route===path); if(!m)return null;
  const t=cleanTitle(query.t),s=cleanTitle(query.s);
  const group=m.secondNavs.find(g=>g.pages.some(p=>p.title===t)) ?? m.secondNavs.find(g=>g.title===s) ?? m.secondNavs[0];
  const page=group.pages.find(p=>p.title===t) ?? group.pages[0];
  return {key:`${m.id}::${page.title}`,path:m.route,second:group.title,third:page.title,label:page.title};
}
