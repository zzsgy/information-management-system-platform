<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from "vue";
import type { ProductionAlarm } from "./productionApi";
import { displayEquipment } from "./productionBoardView";

/** 全厂报警按发生时的设备呈现。选中报警或打开详情后，暂停自动轮换。 */
const props = defineProps<{ alarms: ProductionAlarm[]; focusId: string }>();
const emit = defineEmits<{ open: [batchId: string | null, alarmId: string] }>();
const panel = ref<HTMLElement>(),
  selectedId = ref("");
const paused = ref(
  window.matchMedia("(prefers-reduced-motion: reduce)").matches,
);
const current = computed(
  () => props.alarms.find((a) => a.id === selectedId.value) || props.alarms[0],
);
const index = computed(() => props.alarms.indexOf(current.value));
/** 仅在识别为罐体时展示罐体轮廓，其他设备用仪表符号。 */
const tank = computed(() => /TK\d+|罐/i.test(current.value?.equipment || ""));
let cycle: ReturnType<typeof setInterval>;
function select(id: string) {
  paused.value = true;
  selectedId.value = id;
}
watch(
  () => props.focusId,
  (id) => {
    if (id) select(id);
  },
  { immediate: true },
);
onMounted(() => {
  cycle = setInterval(() => {
    if (
      props.alarms.length < 2 ||
      paused.value ||
      document.hidden ||
      document.querySelector("dialog[open]") ||
      panel.value?.querySelector(".alarm-face:hover,.alarm-face:focus-within")
    )
      return;
    selectedId.value = props.alarms[(index.value + 1) % props.alarms.length].id;
  }, 7000);
});
onUnmounted(() => clearInterval(cycle));
</script>

<template>
  <section ref="panel" class="focus-panel" aria-label="全厂设备报警">
    <header>
      <h2>
        全厂设备报警 <b>{{ alarms.length }}</b>
      </h2>
      <button v-if="alarms.length > 1" class="cycle" @click="paused = !paused">
        {{ index + 1 }} / {{ alarms.length }}　{{
          paused ? "开启轮播" : "暂停轮播"
        }}
      </button>
    </header>
    <template v-if="current">
      <button
        class="alarm-face"
        :key="current.id"
        @click="emit('open', current.batchId, current.id)"
      >
        <svg
          viewBox="0 0 145 154"
          stroke="currentColor"
          stroke-width="1.3"
          stroke-linejoin="round"
          fill="none"
          aria-hidden="true"
        >
          <ellipse
            cx="72"
            cy="127"
            rx="58"
            ry="17"
            fill="currentColor"
            fill-opacity=".05"
            opacity=".6"
          />
          <ellipse
            class="sweep"
            cx="72"
            cy="127"
            rx="69"
            ry="23"
            stroke-dasharray="22 8 2 7"
            opacity=".6"
          />
          <g v-if="tank">
            <path
              d="M40 109v24h9v-21m45 0v21h9v-24M65 33V10q7-5 14 0v23M62 25h20v8H62ZM52 33V21H37v-7m54 19V23h16v-8"
            />
            <path
              d="M31 44c0-20 82-20 82 0v58c0 24-82 24-82 0z"
              fill="currentColor"
              fill-opacity=".1"
            />
            <ellipse cx="72" cy="44" rx="41" ry="13" />
            <path
              d="M31 50c0 20 82 20 82 0M31 95c0 21 82 21 82 0M37 59v40m6-38v44m62-47v43M59 41h26l-5-7H64zM72 42v48m-21-3 21 4 21-4-8 8H59zM113 78h9v16h-9M72 120v8"
            />
            <path d="M28 65h7m-7 7h7m-7 7h7m-7 7h7" stroke-width="2.7" />
          </g>
          <g v-else>
            <path
              d="M27 67 72 41l45 26v46l-45 21-45-21zM27 67l45 20 45-20M72 87v47"
              fill="currentColor"
              fill-opacity=".09"
            />
            <rect
              x="44"
              y="21"
              width="56"
              height="41"
              rx="8"
              fill="var(--f-panel)"
            />
            <path
              d="M53 43h8l5-10 9 18 5-8h11M35 83l25 11m-25-5 25 11m-25-5 25 11m29 4 19-9"
            />
          </g>
          <g stroke="var(--f-red)" transform="translate(113 55)">
            <circle r="15" class="beacon" />
            <circle r="9" fill="var(--f-panel)" />
            <path d="M0 -5v6m0 3v1" stroke-width="2.4" />
          </g>
        </svg>
        <span class="face-copy">
          <strong :title="current.equipment">{{
            displayEquipment(current.equipment)
          }}</strong>
          <span
            >{{ current.workshop }} ·
            {{ current.nodeName || "工序待核对" }}</span
          >
          <b
            >{{ current.sampleAlarm ? "模拟" : "" }}{{ current.instrument }} ·
            触发值</b
          >
          <span class="reading"
            ><em>{{ current.value }}</em> {{ current.unit }}</span
          >
          <span
            >{{ current.direction === "HIGH" ? "上限" : "下限" }}
            {{ current.limitValue }} {{ current.unit }}</span
          >
          <span class="target">{{ current.batchNo || "批号待核对" }} ↗</span>
        </span>
      </button>
      <div class="alarm-list board-scroll">
        <button
          v-for="a in alarms"
          :key="a.id"
          :class="{ chosen: current.id === a.id }"
          @click="
            select(a.id);
            emit('open', a.batchId, a.id);
          "
        >
          <span
            ><b :title="a.equipment">{{ displayEquipment(a.equipment) }}</b
            ><small
              >{{ a.workshop }} · {{ a.nodeName || "待核对" }}</small
            ></span
          >
          <span
            ><b class="value">{{ a.instrument }} {{ a.value }} {{ a.unit }}</b
            ><small>{{ a.batchNo || "待关联批次" }}</small></span
          >
        </button>
      </div>
    </template>
    <div class="no-alarm" v-else>暂无未恢复的设备报警</div>
  </section>
</template>

<style scoped>
.focus-panel {
  background: var(--f-panel);
  border: 1px solid var(--f-edge);
  border-radius: var(--f-radius);
  display: grid;
  grid-template-rows: 3.1em minmax(0, 1.05fr) minmax(0, 1fr);
  overflow: hidden;
  min-height: 0;
  min-width: 0;
}
header,
.alarm-list button {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 0.7em;
}
header {
  padding: 0 1em;
}
h2 {
  font-size: 1.15em;
  margin: 0;
  letter-spacing: 0.04em;
  color: var(--f-ink);
}
h2 b {
  font-size: 0.95em;
  color: var(--f-red);
  margin-left: 0.35em;
}
button {
  font: inherit;
  cursor: pointer;
  background: transparent;
  color: var(--f-ink);
  border: none;
  border-radius: 0;
  text-align: left;
}
button:hover,
.target {
  color: var(--f-cyan);
}
.cycle,
.face-copy > span {
  color: var(--f-muted);
  font-size: 0.92em;
}
.cycle {
  padding: 0;
}
.alarm-face {
  min-height: 0;
  display: grid;
  grid-template-columns: 42% 1fr;
  align-items: center;
  gap: 0.6em;
  padding: 0.3em 1em 0.3em 0.4em;
  overflow: hidden;
  background:
    radial-gradient(
      ellipse at 10% 56%,
      color-mix(in srgb, var(--f-cyan) 12%, transparent),
      transparent 75%
    ),
    var(--f-soft);
  border-block: 1px solid var(--f-edge);
}
.alarm-face:hover {
  background-color: var(--f-soft);
}
.alarm-face svg {
  width: 100%;
  height: 100%;
  color: var(--f-cyan);
  min-height: 0;
}
.face-copy {
  display: grid;
  align-content: center;
  line-height: 1.39;
  gap: 0.11em;
  min-width: 0;
}
.face-copy > *,
.alarm-list b,
.alarm-list small {
  display: block;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.face-copy strong {
  font-size: 1.16em;
}
.face-copy b,
.face-copy .reading,
.value {
  color: var(--f-red);
}
.face-copy .target {
  color: var(--f-cyan);
}
.reading em {
  font:
    600 2.17em/1.04 "Segoe UI",
    sans-serif;
}
.alarm-list {
  min-height: 0;
  overflow: auto;
  padding: 0.26em 0.5em;
}
.alarm-list button {
  width: 100%;
  padding: 0.25em 0.55em;
  height: 25%;
  min-height: 2.92em;
  line-height: 1.28;
  border-radius: 0.4em;
}
.alarm-list span {
  min-width: 0;
  flex: 1;
}
.alarm-list small {
  color: var(--f-muted);
  font-size: 0.86em;
}
.alarm-list span + span {
  text-align: right;
}
.alarm-list b {
  font-size: 0.96em;
}
.alarm-list button:hover,
.chosen {
  background: var(--f-soft);
  box-shadow: inset 0.15em 0 var(--f-red);
}
.no-alarm {
  grid-row: 2/-1;
  display: grid;
  place-items: center;
  color: var(--f-muted);
}
@media (prefers-reduced-motion: no-preference) {
  .sweep {
    animation: ring 5s linear infinite;
  }
  .beacon {
    animation: pulse 2s ease-in-out infinite;
  }
  .face-copy {
    animation: rise 0.35s ease-out;
  }
}
@keyframes ring {
  to {
    stroke-dashoffset: -78;
  }
}
@keyframes pulse {
  50% {
    opacity: 0.14;
  }
}
@keyframes rise {
  from {
    transform: translateY(3px);
    opacity: 0.5;
  }
}
</style>
