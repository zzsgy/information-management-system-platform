<script setup lang="ts">
import { computed } from "vue";
import Icon from "../preview/PlatformIcon.vue";

/** 宽度来自当前阅读容器，右侧目录向左拖时变宽。 */
const props = defineProps<{
  side: "catalog" | "outline"; label: string; width: number; maxWidth: number; collapsed: boolean;
}>();
const emit = defineEmits<{ resize: [width: number]; toggle: [] }>();
const direction = computed(() => props.side === "catalog" ? 1 : -1);
const action = computed(() => (props.collapsed ? "展开" : "收起") + props.label);
let drag: { pointer: number; x: number; width: number } | undefined;

function resize(width: number) {
  emit("resize", Math.min(props.maxWidth, Math.max(160, Math.round(width))));
}
function start(event: PointerEvent) {
  if (!event.isPrimary || event.button !== 0) return;
  (event.currentTarget as HTMLElement).setPointerCapture(event.pointerId);
  drag = { pointer: event.pointerId, x: event.clientX, width: props.width };
}
function move(event: PointerEvent) {
  if (drag?.pointer === event.pointerId)
    resize(drag.width + (event.clientX - drag.x) * direction.value);
}
function step(event: KeyboardEvent) {
  const widths: Record<string, number> = {
    ArrowLeft: props.width - 16 * direction.value, ArrowRight: props.width + 16 * direction.value,
    Home: 160, End: props.maxWidth,
  };
  if (!(event.key in widths)) return;
  event.preventDefault();
  resize(widths[event.key]!);
}
</script>

<template>
  <div class="reader-rail-tools">
    <h2 v-if="!collapsed">{{ label }}</h2>
    <button type="button" :title="action" :aria-label="action" :aria-expanded="!collapsed"
      :aria-controls="'reader-' + side" @click="emit('toggle')">
      <Icon name="chevron" :size="15" :class="{ 'points-left': (side === 'catalog') !== collapsed }" />
      <span v-if="!collapsed">收起</span>
    </button>
    <div v-if="!collapsed" class="reader-rail-grip" role="separator" tabindex="0"
      aria-orientation="vertical" :aria-label="'调整' + label + '宽度'" :aria-controls="'reader-' + side"
      :aria-valuemin="160" :aria-valuemax="maxWidth" :aria-valuenow="width" :aria-valuetext="width + ' 像素'"
      :title="'拖动调整' + label + '宽度，也可使用左右方向键'" @pointerdown="start" @pointermove="move"
      @lostpointercapture="drag = undefined" @keydown="step"></div>
  </div>
</template>
