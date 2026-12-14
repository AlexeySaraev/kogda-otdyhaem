const assert=require('node:assert/strict');
const M=require('./dist/model.js');
const mon=M.dayIndex('2026-12-14');
const ps=M.seed(mon);
assert(ps.every(M.valid));
assert.deepEqual(M.busy(ps[0],mon),[[480,720],[960,1200]]);
assert.deepEqual(M.busy(ps[1],mon),[[0,480]]);
assert.deepEqual(M.free(ps,mon),[[720,960],[1200,1440]]);
assert.deepEqual(M.busy(ps[1],mon-1),[[0,480],[1200,1440]]);
assert.deepEqual(M.free([],mon),[[0,1440]]);
const a={...ps[0],pattern:'1/3',hours:'full'};
assert.deepEqual(M.busy(a,mon),[[480,1440]]);
assert.deepEqual(M.busy(a,mon+1),[[0,480]]);
assert.deepEqual(M.busy(a,mon+2),[]);
const b={...ps[0],pattern:'5/2'};
assert(M.on(b,mon).length>0);
assert.deepEqual(M.on(b,mon+5),[]);
assert.deepEqual(M.on({...b,overrides:{'2026-12-14':'off'}},mon),[]);
assert.deepEqual(M.on({...b,overrides:{'2026-12-19':'night'}},mon+5),[[1200,1920]]);
assert.deepEqual(M.free([{...a,overrides:{'2026-12-13':'full'}}],mon),[]);
assert.deepEqual(M.free(ps,mon,600,1080),[[720,960]]);
assert(!M.valid({...a,pattern:'constructor'}));
const first=M.nextFree(ps,mon,1020,180,480);
assert.deepEqual(first,[
  {day:mon,start:1200,end:1440},
  {day:mon+1,start:1200,end:1440},
  {day:mon+2,start:1020,end:1200}
]);
assert.deepEqual(M.nextFree(ps,mon,0,180,0)[0],{day:mon,start:720,end:960});
assert.deepEqual(M.nextFree(ps,mon,0,180,1260)[0],{day:mon,start:1260,end:1440});
assert(M.nextFree(ps,mon,0,180,1261)[0].day>mon);
assert(M.nextFree(ps,mon,0,180,1440)[0].day>mon);
assert.deepEqual(M.nextFree(ps,mon,1380,61,0),[]);
assert.deepEqual(M.nextFree(ps.slice(0,1),mon,0,1,0),[]);
assert.deepEqual(M.nextFree(ps,mon,0,0,0),[]);
assert(M.nextFree(ps,mon,1020,180,0).every((w,i,all)=>w.start>=1020&&w.end-w.start>=180&&(!i||w.day>=all[i-1].day)));
const maliciousOverride={...ps[0],overrides:{'2026-12-14':'constructor'}};
assert.deepEqual(M.busy(maliciousOverride,mon),M.busy(ps[0],mon));
console.log('26 checks passed');
