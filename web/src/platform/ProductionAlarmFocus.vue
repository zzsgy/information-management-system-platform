<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from "vue";
import type { ProductionAlarm } from "./productionApi";

/** 巡播读取当前筛选范围的未恢复报警，刷新后按记录 ID 保住选择。 */
const props = defineProps<{ alarms: ProductionAlarm[] }>();
const emit = defineEmits<{ open: [batchId: string | null, alarmId: string] }>();
const selectedId = ref(""), paused = ref(false);
const panel = ref<HTMLElement>();
const index = computed(() => Math.max(0, props.alarms.findIndex(a => a.id === selectedId.value)));
const alarm = computed(() => props.alarms[index.value]);
let cycle: ReturnType<typeof setInterval>;
const reduced = window.matchMedia("(prefers-reduced-motion: reduce)");
function move(offset: number) {
  const count = props.alarms.length;
  if (count) selectedId.value = props.alarms[(index.value + offset + count) % count].id;
}
onMounted(() => {
  paused.value = reduced.matches;
  cycle = setInterval(() => {
    // 阅读卡片或打开详情时停在本条，“开启轮播”按钮保有焦点时仍能继续播放。
    if (props.alarms.length > 1 && !paused.value && !document.hidden && !document.querySelector("dialog[open]") &&
        !panel.value?.querySelector(".focus-face:hover, .focus-face:focus-within")) move(1);
  }, 7000);
});
onUnmounted(() => clearInterval(cycle));
</script>

<template>
  <section ref="panel" class="board-pane focus-panel" aria-label="报警聚焦">
    <header class="pane-title"><h2>报警聚焦</h2><span v-if="alarm" class="focus-pager">{{ index + 1 }} / {{ alarms.length }}</span></header>
    <template v-if="alarm">
      <div :key="alarm.id" class="focus-face">
        <span class="target" aria-hidden="true"><i></i></span>
        <small class="focus-state">{{ alarm.sampleAlarm ? '模拟报警' : '设备报警' }} · 未恢复</small>
        <h3>{{ alarm.equipment }}</h3>
        <p>{{ alarm.workshop }} · {{ alarm.nodeName || '工序待核对' }}</p>
        <div class="meter"><div><small>{{ alarm.instrument }} · 触发读数</small><strong>{{ alarm.value }} <em>{{ alarm.unit }}</em></strong></div>
          <div><small>{{ alarm.direction === 'HIGH' ? '上限' : '下限' }}</small><b>{{ alarm.limitValue }} <em>{{ alarm.unit }}</em></b></div></div>
        <button class="focus-link" @click="emit('open', alarm.batchId, alarm.id)">{{ alarm.batchNo || '批号待核对' }} ↗</button>
      </div>
      <footer v-if="alarms.length > 1" class="focus-actions">
        <button @click="paused = !paused">{{ paused ? '开启轮播' : '暂停轮播' }}</button>
        <div><button aria-label="上一条报警" @click="move(-1)">‹</button><button aria-label="下一条报警" @click="move(1)">›</button></div>
      </footer>
    </template>
    <p v-else class="board-empty">当前范围内没有未恢复的报警。</p>
  </section>
</template>

<style scoped>
.focus-panel {display:flex;flex-direction:column;min-width:0}
.focus-pager {font:600 12px Consolas,monospace;color:var(--sub)}
.focus-face {position:relative;isolation:isolate;flex:1;overflow:hidden;border:1px solid color-mix(in srgb,var(--warm) 23%,var(--edge));border-radius:9px;margin-top:13px;padding:14px 16px;background:linear-gradient(112deg,var(--surface),var(--alarm-bg));animation:signal-in .35s ease-out}
@keyframes signal-in {from {opacity:.5;transform:translateY(4px)}}
.focus-state {display:inline-flex;align-items:center;gap:7px;color:var(--warm);font-size:11px;font-weight:650}
.focus-state::before {content:"";background:var(--warm);width:6px;height:6px;border-radius:50%}
.focus-face h3 {position:relative;margin:10px 0 3px;font-size:clamp(18px,1.5vw,24px);line-height:1.25;color:var(--ink);overflow-wrap:anywhere}
.focus-face p,.meter small {color:var(--sub);font-size:12px;margin:0}
.target {pointer-events:none;z-index:-1;position:absolute;width:116px;height:116px;right:-24px;top:-25px;border-radius:50%;background:repeating-radial-gradient(circle,transparent 0 12px,color-mix(in srgb,var(--warm) 16%,transparent) 13px 14px);opacity:.8}
.target i {display:block;width:100%;height:100%;border-radius:50%;background:conic-gradient(transparent 76%,color-mix(in srgb,var(--warm) 18%,transparent) 99%,transparent);animation:target-sweep 7s linear infinite}
@keyframes target-sweep {to {transform:rotate(360deg)}}
.meter {display:flex;align-items:stretch;gap:18px;margin:17px 0 13px;font-variant-numeric:tabular-nums}
.meter > div {display:flex;flex-direction:column;justify-content:space-between;gap:4px;min-width:0}
.meter > div + div {border-left:1px solid var(--edge);padding-left:16px}
.meter strong,.meter b {font:600 clamp(26px,2.7vw,43px)/1.15 Bahnschrift,Consolas,monospace;color:var(--warm);overflow-wrap:anywhere}
.meter b {font-size:clamp(20px,2vw,30px);color:var(--ink)}
.meter em {font:500 12px/1 sans-serif;color:var(--sub);white-space:nowrap}
.focus-link {font-size:12px;padding:5px 9px;color:var(--ink);max-width:100%;overflow-wrap:anywhere}
.focus-actions {display:flex;align-items:center;justify-content:space-between;margin-top:10px}
.focus-actions div {display:flex;gap:5px}
.focus-actions button {font-size:12px;padding:3px 9px}
.focus-actions div button {font:18px/1.1 sans-serif;min-width:30px}
@media(prefers-reduced-motion:reduce){.target i,.focus-face{animation:none}}
</style>
