<script setup lang="ts">
import { computed } from "vue";
import type { ProductionBatch, ProductionRoute } from "./productionApi";

/** 列代表业务阶段，行代表原生产路线。B33 跨车间分装时仍在原路线这行。 */
const props = defineProps<{
  routes: ProductionRoute[];
  batches: ProductionBatch[];
  stages: { code: string; name: string }[];
  affected: Set<string>;
  selectedRoute: string;
  selectedStage: string;
}>();
const emit = defineEmits<{ pick: [route: string, stage: string]; stage: [code: string]; open: [id: string] }>();
const lanes = computed(() => props.routes.map(route => {
  const batches = props.batches.filter(b => b.routeCode === route.code);
  return {
    route,
    moving: batches.some(b => b.stage !== "stored"),
    cells: props.stages.map(stage => {
      const here = batches.filter(b => b.stage === stage.code);
      const nodes = [...new Set(here.map(b => b.nodeName))];
      return { stage, here, alarm: here.some(b => props.affected.has(b.id)), caption: nodes.join(" / ") };
    })
  };
}));
const picked = computed(() => props.batches.filter(b => b.routeCode === props.selectedRoute && b.stage === props.selectedStage));
</script>

<template>
  <section class="route-map board-pane" aria-label="生产路线分布">
    <header class="pane-title"><h2>生产路线分布</h2><div class="map-key"><span>有批次</span><span>有关联报警</span></div></header>
    <div class="map-scroll" tabindex="0" aria-label="按产品路线和生产阶段查看批次">
      <div class="map-canvas">
        <div class="map-head"><b>原生产车间 / 产品</b><button v-for="s in stages" :key="s.code"
          :aria-pressed="!selectedRoute && selectedStage === s.code" :title="'查看全部路线的' + s.name + '批次'"
          @click="emit('stage', s.code)">{{ s.name }} <b>{{ batches.filter(b => b.stage === s.code).length }}</b></button></div>
        <div v-for="lane in lanes" :key="lane.route.code" class="map-lane" :class="{ moving: lane.moving }">
          <div class="lane-name"><small>{{ lane.route.workshop }}</small><strong>{{ lane.route.name.replace(lane.route.workshop + ' ', '') }}</strong></div>
          <div v-for="cell in lane.cells" :key="cell.stage.code" class="station">
            <button v-if="cell.here.length" type="button" :class="{ alert: cell.alarm }"
              :aria-pressed="selectedRoute === lane.route.code && selectedStage === cell.stage.code"
              :aria-label="lane.route.name + '，' + cell.stage.name + '，' + cell.here.length + '批，' + cell.caption"
              :title="cell.caption" @click="emit('pick', lane.route.code, cell.stage.code)">
              <b>{{ cell.here.length }}</b><small>{{ cell.caption }}</small>
            </button>
            <i v-else class="empty-station" aria-label="此阶段暂无批次"></i>
          </div>
        </div>
        <p v-if="!lanes.length" class="board-empty">当前范围暂无生产路线。</p>
      </div>
    </div>
    <footer class="map-foot">
      <template v-if="selectedRoute">
        <b>选中节点</b>
        <button v-for="batch in picked" :key="batch.id" class="map-batch" @click="emit('open', batch.id)">{{ batch.batchNo }} ↗</button>
        <span v-if="!picked.length">该节点的批次已转序</span>
        <button class="map-clear" @click="emit('pick', selectedRoute, selectedStage)">清除选择</button>
      </template>
      <template v-else><b>{{ lanes.length }} 条路线</b><span>点击亮起的节点，查看该阶段的批号</span></template>
    </footer>
  </section>
</template>

<style scoped>
.route-map { overflow: hidden; }
.map-key, .map-foot { display:flex; align-items:center; gap:14px; flex-wrap:wrap; font-size:12px; color:var(--sub); }
.map-key span::before { content:""; display:inline-block; width:7px; height:7px; margin-right:6px; border-radius:50%; background:var(--accent); }
.map-key span:last-child::before { background:var(--warm); }
.map-scroll { overflow-x:auto; margin: 14px -2px 0; }
.map-canvas { min-width:630px; background:radial-gradient(var(--edge) .8px,transparent .9px) 0 0/13px 13px; }
.map-head, .map-lane { display:grid; grid-template-columns:minmax(96px,1.2fr) repeat(6,minmax(0,1fr)); }
.map-head { align-items:center; color:var(--sub); background:var(--surface); font-size:12px; text-align:center; padding-bottom:9px; border-bottom:1px solid var(--edge); }
.map-head b { text-align:left; font-weight:500; }
.map-head button { border:0; padding:4px 1px; background:transparent; font:inherit; color:var(--sub); }
.map-head button b {font-family:Consolas,monospace; color:var(--ink)}
.map-head button:hover,.map-head button[aria-pressed=true] {color:var(--accent)}
.map-lane { min-height:53px; border-bottom:1px solid color-mix(in srgb,var(--edge) 52%,transparent); }
.lane-name { display:grid; align-content:center; gap:2px; background:var(--surface); }
.lane-name small { color:var(--accent); font:600 10px/1.2 Consolas,monospace; letter-spacing:.1em; }
.lane-name strong { color:var(--ink); font-size:13px; }
.station { display:grid; align-items:center; justify-items:center; position:relative; }
.station::before { content:""; position:absolute; top:50%; left:0; right:0; height:1px; background:var(--card-line); }
.station:nth-child(2)::before {left:50%} .station:last-child::before {right:50%}
.moving .station:not(:last-child)::after { content:""; pointer-events:none; position:absolute; left:50%; top:calc(50% - 1px); width:100%; height:2px; background:linear-gradient(90deg,transparent 32%,color-mix(in srgb,var(--accent) 18%,transparent) 43%,var(--accent) 50%,transparent 52%) 0 0/200% 100%; filter:drop-shadow(0 0 2px var(--accent)); animation:pipe-travel 3.4s linear infinite; }
.map-lane:nth-child(2n) .station::after {animation-delay:-1.6s}
@keyframes pipe-travel { from {background-position:100% 0} to {background-position:-100% 0} }
.empty-station { z-index:1; width:7px; height:7px; background:var(--surface); border:1px solid var(--card-line); border-radius:50%; }
.station button { --lamp:var(--accent); color:var(--lamp); position:relative; z-index:1; min-width:32px; height:48px; max-width:100%; padding:0; border:0; background:none; display:grid; place-items:center; }
.station .alert { --lamp:var(--warm); }
.station button b { display:grid; place-items:center; border-radius:8px; min-width:30px; height:24px; background:var(--surface); box-shadow:inset 0 0 10px color-mix(in srgb,var(--lamp) 17%,transparent),0 0 8px color-mix(in srgb,var(--lamp) 22%,transparent); border:1px solid var(--lamp); font:650 16px/1 Consolas,monospace; }
.station .alert b { animation:station-glow 3s ease-in-out infinite; }
@keyframes station-glow { 50% {box-shadow:0 0 0 4px color-mix(in srgb,var(--lamp) 14%,transparent),0 0 12px color-mix(in srgb,var(--lamp) 30%,transparent)} }
.station button small { position:absolute; top:calc(50% + 13px); width:max-content; max-width:100%; overflow:hidden; text-overflow:ellipsis; white-space:nowrap; font-size:10px; line-height:1.2; color:var(--sub); }
.station button {width:100%}
.station button[aria-pressed=true] b,.station button:hover b { color:var(--surface); background:var(--lamp); }
.map-foot { margin-top:12px; gap:9px; min-height:25px; }
.map-foot b {color:var(--ink)}
.map-foot button {font:inherit; padding:3px 8px}
.map-clear {margin-left:auto}
@media (prefers-reduced-motion:reduce) { .moving .station::after,.station .alert b { animation:none!important; } }
</style>
