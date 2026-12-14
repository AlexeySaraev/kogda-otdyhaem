'use strict';
const M=CalendarDemo,$=id=>document.getElementById(id);
const fmt=new Intl.DateTimeFormat('ru-RU',{timeZone:'UTC',weekday:'long',month:'long',day:'numeric'});
const monthFmt=new Intl.DateTimeFormat('ru-RU',{timeZone:'UTC',month:'long',year:'numeric'});
const key='rest-calendar-demo.v1';
const hours={day:'Дневная · 09:00–18:00',night:'Ночная · 20:00–08:00',split:'Разбитая · 08:00–12:00 и 16:00–20:00',full:'Суточная · 08:00–08:00'};
const date=(v)=>new Date(v*86400000);
const capitalize=s=>s[0].toUpperCase()+s.slice(1);
const time=m=>String(Math.floor(m/60)).padStart(2,'0')+':'+String(m%60).padStart(2,'0');
const show=([a,b])=>time(a)+'–'+time(b);
const calendarDay=d=>M.dayIndex([d.getFullYear(),String(d.getMonth()+1).padStart(2,'0'),String(d.getDate()).padStart(2,'0')].join('-'));
const today=calendarDay(new Date());
let selected=M.dayIndex(M.iso(today)), month;
let profiles=M.seed(today), mode, quickQuery;
try{const p=JSON.parse(localStorage.getItem(key));if(Array.isArray(p)&&p.length===2&&p.every(M.valid))profiles=p}catch{}
function node(tag,txt='',cls){const t=document.createElement(tag);t.textContent=txt;if(cls)t.className=cls;return t}
function base(n){const dt=date(n);dt.setUTCDate(1);return dt}
function draw(){
  $('month').textContent=capitalize(monthFmt.format(month));
  const first=month.getTime()/86400000, beginning=first-M.mod(first+3,7);
  const end=new Date(month);end.setUTCMonth(end.getUTCMonth()+1);
  const count=Math.ceil((end.getTime()/86400000-beginning)/7)*7;
  $('days').replaceChildren(...Array.from({length:count},(_,i)=>{
    const n=beginning+i,d=date(n),b=node('button','','date');
    b.type='button'; b.setAttribute('aria-label',fmt.format(d));b.setAttribute('aria-pressed',String(n===selected));
    if(n===today)b.classList.add('today');
    if(d.getUTCMonth()!==month.getUTCMonth())b.classList.add('out');
    b.append(node('span',d.getUTCDate(),'num'));
    const marks=node('span','','bars');marks.setAttribute('aria-hidden','true');
    profiles.forEach((p,j)=>marks.append(node('i','','bar '+(j?'b ':'')+(M.busy(p,n).length?'':'off'))));
    b.append(marks);b.dataset.day=n;b.addEventListener('click',()=>select(n,true));return b
  }));
  $('legend').replaceChildren(...profiles.map((p,j)=>{const label=node('span');label.append(node('i','','bar'+(j?' b':'')),document.createTextNode(p.name+' · '+p.pattern));return label}));
  $('day').textContent=capitalize(fmt.format(date(selected)));
  $('shifts').replaceChildren(...profiles.map((p,j)=>{
    const block=node('div'), label=node('strong');
    const ws=M.busy(p,selected);
    label.append(node('i','','bar'+(j?' b':'')),document.createTextNode(p.name));
    block.append(label,node('p',ws.length?ws.map(show).join(' · '):'Выходной'));return block
  }));
  const free=M.free(profiles,selected);
  $('free').replaceChildren(...(free.length?free.map(interval=>node('li',interval[0]===0&&interval[1]===1440?'Весь день':show(interval))):[node('li','Нет общих свободных окон')]));
}
function select(n,focus=false){selected=n;month=base(n);draw();if(focus)$('days').querySelector('[aria-pressed="true"]')?.focus()}
function navigate(by){
  const next=new Date(month);next.setUTCMonth(next.getUTCMonth()+by);
  const last=new Date(next);last.setUTCMonth(last.getUTCMonth()+1);last.setUTCDate(0);
  next.setUTCDate(Math.min(date(selected).getUTCDate(),last.getUTCDate())); select(next.getTime()/86400000)
}
function field(name,input,wide=false){const l=node('label',name,wide?'wide':'');l.append(input);return l}
function choices(items,value,name){const s=node('select');s.name=name;for(const [v,t] of items){const o=node('option',t);o.value=v;s.append(o)}s.value=value;return s}
function open(which){
  mode=which;$('dialogtitle').textContent=which==='profiles'?'Настроить графики':'Смены на '+fmt.format(date(selected));
  $('fields').replaceChildren(...profiles.map((p,j)=>{
    const group=node('fieldset','','fields');group.append(node('legend',p.name));
    if(which==='profiles'){
      const name=node('input');name.required=true;name.maxLength=32;name.name='name'+j;name.value=p.name;
      const anchor=node('input');anchor.required=true;anchor.type='date';anchor.name='anchor'+j;anchor.value=p.anchor;anchor.min='1900-01-01';anchor.max='2100-12-31';
      group.append(field('Имя',name),field('Ритм',choices(Object.entries(M.patterns).map(([v,d])=>[v,v+' · '+d.label]),p.pattern,'pattern'+j)),field('Первый рабочий день цикла (кроме 5/2)',anchor,true),field('Часы смены',choices(Object.entries(hours),p.hours,'hours'+j),true))
    }else{
      group.append(field('Смена',choices([['auto','По графику'],['off','Выходной'],...Object.entries(hours)],p.overrides[M.iso(selected)]||'auto','override'+j),true));
    }
    return group
  }));$('dialog').showModal()
}
$('form').addEventListener('submit',e=>{
  e.preventDefault();const f=new FormData(e.currentTarget);
  if(mode==='profiles'&&[0,1].some(i=>!String(f.get('name'+i)).trim())){const t=e.currentTarget.elements.namedItem([0,1].find(i=>!String(f.get('name'+i)).trim())===0?'name0':'name1');t.value='';t.reportValidity();return}
  profiles=profiles.map((p,j)=>{
    if(mode==='profiles')return {...p,name:String(f.get('name'+j)).trim(),pattern:f.get('pattern'+j),anchor:f.get('anchor'+j),hours:f.get('hours'+j)};
    const value=f.get('override'+j),overrides={...p.overrides};
    if(value==='auto')delete overrides[M.iso(selected)];else overrides[M.iso(selected)]=value;
    return {...p,overrides}
  });
  try{localStorage.setItem(key,JSON.stringify(profiles))}catch{if(!document.querySelector('.no-store'))document.querySelector('.note').append(node('p','Браузер заблокировал сохранение: изменения пропадут после перезагрузки.','no-store'))}
  $('dialog').close();draw();renderQuick()
});
function renderQuick(now=new Date()){
  if(!quickQuery)return;
  const minute=now.getHours()*60+now.getMinutes()+(now.getSeconds()||now.getMilliseconds()?1:0);
  const hits=M.nextFree(profiles,calendarDay(now),quickQuery.after,quickQuery.minimum,minute);
  const output=$('quick-results');
  output.hidden=false;
  if(!hits.length){
    output.replaceChildren(node('p','За 60 дней нет подходящих окон. Попробуй меньше минут или более раннее время.','quick-empty'));
    return;
  }
  const list=node('ol','','quick-list');
  for(const entry of hits){
    const row=node('li'),button=node('button','','quick-hit');button.type='button';
    button.append(node('span',capitalize(fmt.format(date(entry.day)))),node('strong',show([entry.start,entry.end])));
    const minutes=entry.end-entry.start,h=Math.floor(minutes/60),m=minutes%60;
    button.append(node('span',[h?h+' ч':'',m?m+' мин':''].filter(Boolean).join(' '),'quick-length'));
    button.addEventListener('click',()=>select(entry.day,true));
    row.append(button);list.append(row);
  }
  output.replaceChildren(list);
}
$('quick-form').addEventListener('input',()=>{
  quickQuery=undefined;
  const out=$('quick-results');out.replaceChildren();out.hidden=true;
});
$('quick-form').addEventListener('submit',e=>{
  e.preventDefault();
  const value=$('quick-after').value,minimum=$('quick-minimum').valueAsNumber;
  if(!/^\d{2}:\d{2}$/.test(value)||!Number.isInteger(minimum)||minimum<1||minimum>M.DAY)return;
  const [hours,minutes]=value.split(':').map(Number);
  quickQuery={after:hours*60+minutes,minimum};
  renderQuick();
});
$('edit').onclick=()=>open('profiles');$('override').onclick=()=>open('override');
$('prev').onclick=()=>navigate(-1);$('next').onclick=()=>navigate(1);
$('home').onclick=()=>select(today);$('cancel').onclick=$('close').onclick=()=>$('dialog').close();
$('days').addEventListener('keydown',e=>{const delta={ArrowLeft:-1,ArrowRight:1,ArrowUp:-7,ArrowDown:7}[e.key];if(delta&&e.target.matches('button.date')){e.preventDefault();select(Number(e.target.dataset.day)+delta,true)}});
select(today);
