<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from "vue";
import Icon from "./ProductionBoardIcon.vue";
import {
  displayAlarm,
  alarmDeviation,
  markerOffset,
} from "./productionBoardAlarms";
import type { ProductionAlarm } from "./productionApi";
import { displayEquipment } from "./productionBoardView";

/** 全厂报警按发生时的设备呈现。选中报警或打开详情后，暂停自动轮换。 */
const props = defineProps<{
  alarms: ProductionAlarm[];
  focusId: string;
  stamp: (date: string) => string;
}>();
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
      panel.value?.matches(":hover, :focus-within")
    )
      return;
    selectedId.value = props.alarms[(index.value + 1) % props.alarms.length].id;
  }, 7000);
});
onUnmounted(() => clearInterval(cycle));

const offset = computed(() => current.value && markerOffset(current.value));
const high = computed(() => current.value?.direction === "HIGH");

/** 按警报主键定位，刷新后即使顺序改变也保留当前查看的记录。 */
function change(delta: number) {
  select(
    props.alarms[
      (index.value + delta + props.alarms.length) % props.alarms.length
    ].id,
  );
}
function open(a: ProductionAlarm) {
  select(a.id);
  emit("open", a.batchId, a.id);
}
</script>
<template>
  <section class="alarms panel" ref="panel" aria-label="全厂设备报警">
    <header class="bar">
      <h2>
        全厂设备报警
        <em :class="{ red: alarms.length }">{{ alarms.length }}</em>
      </h2>
      <div class="pages" v-if="alarms.length > 1">
        <button aria-label="上一条报警" @click="change(-1)">
          <Icon name="prev" /></button
        ><span>{{ index + 1 }} / {{ alarms.length }}</span
        ><button aria-label="下一条报警" @click="change(1)">
          <Icon name="next" /></button
        ><button
          :title="paused ? '开启轮播' : '暂停轮播'"
          :aria-label="paused ? '开启轮播' : '暂停轮播'"
          @click="paused = !paused"
        >
          <Icon :name="paused ? 'play' : 'pause'" />
        </button>
      </div>
    </header>
    <template v-if="current">
      <button
        class="alarmHero"
        :key="current.id"
        @click="open(current)"
        :title="
          current.equipment +
          ' · ' +
          current.instrument +
          ' · ' +
          (current.batchNo || '待关联批号')
        "
      >
        <div class="space">
          <b>{{ displayEquipment(current.equipment) }}</b
          ><span class="red signal"
            ><Icon name="warn" />{{ current.sampleAlarm ? "模拟 · " : ""
            }}{{ displayAlarm(current) }}</span
          >
        </div>
        <div class="subtitle">
          <span class="point"
            >{{ current.workshop }} ·
            {{ current.nodeName || "工序待核对" }}</span
          ><span class="alarm-batch">{{ current.batchNo || "待关联批号" }}</span
          ><Icon name="expand" />
        </div>
        <div class="reading">
          <b>{{ current.value }}</b
          ><span>{{ current.unit }}</span
          ><small
            >{{ high ? "高于上限" : "低于下限" }} {{ alarmDeviation(current) }}
            {{ current.unit }}</small
          >
        </div>
        <div
          v-if="offset"
          class="measure"
          :style="{ '--offset': offset }"
          :class="{ low: !high }"
          aria-hidden="true"
        >
          <i></i><span></span><b></b>
        </div>
        <div class="limits">
          <span
            >{{ high ? "上限" : "下限" }} {{ current.limitValue }}
            {{ current.unit }}</span
          ><span>触发于 {{ stamp(current.occurredAt) }}</span>
        </div>
      </button>
      <div class="alarmRows scroll">
        <button
          class="alarmItem"
          v-for="a in alarms"
          :key="a.id"
          :class="{ chosen: current.id === a.id }"
          @click="open(a)"
          :title="
            a.equipment +
            ' · ' +
            a.nodeName +
            ' · ' +
            (a.batchNo || '待关联批号') +
            ' · ' +
            displayAlarm(a)
          "
        >
          <strong>{{ displayEquipment(a.equipment) }}</strong
          ><span
            >{{ a.nodeName || "待核对"
            }}<small>{{ a.batchNo || "待关联批号" }}</small></span
          ><b
            ><small
              >{{ a.sampleAlarm ? "模拟 · " : "" }}{{ a.instrument }}</small
            >{{ a.value }} {{ a.unit }}</b
          >
        </button>
      </div>
    </template>
    <p v-else class="empty">暂无未恢复的设备报警</p>
  </section>
</template>
