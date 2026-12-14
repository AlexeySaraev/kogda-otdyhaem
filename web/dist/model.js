(function(root,factory){if(typeof module==='object')module.exports=factory();else root.CalendarDemo=factory()})(globalThis,()=>{
  const DAY=1440;
  const patterns={
    '2/2':{cycle:4,on:2,label:'Два рабочих · два выходных'},
    '3/3':{cycle:6,on:3,label:'Три рабочих · три выходных'},
    '1/3':{cycle:4,on:1,label:'Сутки через трое'},
    '5/2':{label:'Понедельник — пятница'}
  };
  const presets={
    night:[[1200,1920]],day:[[540,1080]],split:[[480,720],[960,1200]],full:[[480,1920]]
  };
  const dayIndex=s=>Math.floor(Date.parse(s+'T00:00:00Z')/86400000);
  const iso=n=>new Date(n*86400000).toISOString().slice(0,10);
  const mod=(a,b)=>((a%b)+b)%b;
  function on(p,n){
    const shift=p.overrides?.[iso(n)];
    if(shift==='off')return [];
    if(Object.hasOwn(presets,shift))return presets[shift];
    if(p.pattern==='5/2')return mod(n+3,7)<5?presets[p.hours]:[];
    const r=patterns[p.pattern];
    return mod(n-dayIndex(p.anchor),r.cycle)<r.on?presets[p.hours]:[];
  }
  function busy(p,n){
    return [n-1,n].flatMap(d=>on(p,d).map(([a,b])=>[Math.max(0,a+(d-n)*DAY),Math.min(DAY,b+(d-n)*DAY)]))
      .filter(x=>x[0]<x[1]).sort((a,b)=>a[0]-b[0]);
  }
  function free(profiles,n,lo=0,hi=DAY){
    let cursor=lo,out=[];
    for(const [a,b] of profiles.flatMap(p=>busy(p,n)).sort((a,b)=>a[0]-b[0])){
      const start=Math.max(lo,a),end=Math.min(hi,b);
      if(start>=end)continue;
      if(start>cursor)out.push([cursor,start]);
      cursor=Math.max(cursor,end);
    }
    if(cursor<hi)out.push([cursor,hi]);
    return out;
  }
  function nextFree(profiles,n,after,minimum,minuteNow){
    if(profiles.length<2||!Number.isInteger(n)||![after,minimum,minuteNow].every(Number.isInteger)
      ||after<0||after>=DAY||minimum<1||minimum>DAY||minuteNow<0||minuteNow>DAY)return [];
    const result=[];
    for(let i=0;i<60;i++){
      const lo=i===0?Math.max(after,minuteNow):after;
      if(lo>=DAY)continue;
      for(const [a,b] of free(profiles,n+i,lo)){
        if(b-a<minimum)continue;
        result.push({day:n+i,start:a,end:b});
        if(result.length===3)return result;
      }
    }
    return result;
  }
  function seed(n){
    const mon=n-mod(n+3,7);
    return [
      {name:'Мой график',pattern:'2/2',anchor:iso(mon),hours:'split',overrides:{}},
      {name:'Второй график',pattern:'2/2',anchor:iso(mon-2),hours:'night',overrides:{[iso(mon-1)]:'night'}}
    ];
  }
  function valid(p){return p&&typeof p.name==='string'&&p.name.trim()&&Object.hasOwn(patterns,p.pattern)&&Object.hasOwn(presets,p.hours)&&/^\d{4}-\d{2}-\d{2}$/.test(p.anchor)&&Number.isFinite(dayIndex(p.anchor))&&p.overrides&&typeof p.overrides==='object'&&!Array.isArray(p.overrides)}
  return {DAY,patterns,presets,dayIndex,iso,mod,on,busy,free,nextFree,seed,valid};
});
