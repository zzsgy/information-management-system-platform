<script setup lang="ts">
import { computed, defineAsyncComponent, ref } from "vue";
import SelectionDialog from "./SelectionDialog.vue";

defineOptions({ inheritAttrs: false });
const CalendarPanel = defineAsyncComponent(
  () => import("./SelectionCalendar.vue"),
);
const props = defineProps<{
  type: "date" | "month" | "datetime-local";
  modelValue?: string | null;
  min?: string;
  max?: string;
  step?: string;
  required?: boolean;
  readonly?: boolean;
  disabled?: boolean;
  timeZone?: string;
}>();
const emit = defineEmits<{ "update:modelValue": [string]; change: [string] }>();
const field = ref<HTMLInputElement>();
const opened = ref(false);
const day = ref(""),
  hour = ref("00"),
  minute = ref("00"),
  second = ref("00"),
  millis = ref("000");
const withTime = computed(() => props.type === "datetime-local");
const withSeconds = computed(() => Number(props.step ?? 60) < 60);
const withMillis = computed(() => Number(props.step ?? 60) < 1);
const pad = (n: number) => String(n).padStart(2, "0");
const hours = Array.from({ length: 24 }, (_, i) => pad(i));
const minutes = Array.from({ length: 60 }, (_, i) => pad(i));
const draft = computed(() => {
  if (!day.value || !withTime.value) return day.value;
  const seconds = withSeconds.value ? ":" + second.value : "";
  const fraction = withMillis.value ? "." + millis.value.padStart(3, "0") : "";
  return day.value + "T" + hour.value + ":" + minute.value + seconds + fraction;
});
/** datetime-local 允许省略零秒；统一精度后再比较会议下限和范围端点。 */
function comparable(value: string) {
  if (!withTime.value) return value;
  const [clock, fraction = ""] = value.split(".");
  return (
    (clock.length === 16 ? clock + ":00" : clock) +
    "." +
    fraction.padEnd(3, "0")
  );
}
// 允许将表单草稿清空；必填校验仍由原表单在提交时执行。
const inRange = computed(
  () =>
    !draft.value ||
    ((!props.min || comparable(draft.value) >= comparable(props.min)) &&
      (!props.max || comparable(draft.value) <= comparable(props.max))),
);
const canConfirm = computed(
  () => inRange.value && (!withMillis.value || /^\d{0,3}$/.test(millis.value)),
);

function nowValue() {
  const now = new Date();
  const stamp = new Intl.DateTimeFormat("sv-SE", {
    timeZone: props.timeZone,
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
    hour: "2-digit",
    minute: "2-digit",
    second: "2-digit",
    hourCycle: "h23",
  })
    .format(now)
    .replace(" ", "T");
  if (withMillis.value)
    return stamp + "." + String(now.getMilliseconds()).padStart(3, "0");
  return props.type === "month"
    ? stamp.slice(0, 7)
    : withTime.value
      ? stamp
      : stamp.slice(0, 10);
}
function edit(value: string) {
  day.value = value.split("T")[0];
  hour.value = value.slice(11, 13) || "00";
  minute.value = value.slice(14, 16) || "00";
  second.value = value.slice(17, 19) || "00";
  millis.value = value.slice(20).padEnd(3, "0");
}
function open() {
  if (props.disabled || props.readonly || opened.value) return;
  const value = props.modelValue;
  let initial = value || nowValue();
  if (!value && props.min && comparable(initial) < comparable(props.min))
    initial = props.min;
  if (!value && props.max && comparable(initial) > comparable(props.max))
    initial = props.max;
  edit(initial);
  opened.value = true;
}
/** 浏览器辅助输入也先进入草稿；表单保持最后一次确认值。 */
function nativeEdit(event: Event) {
  const input = event.target as HTMLInputElement;
  const typed = input.value;
  input.value = props.modelValue || "";
  open();
  edit(typed);
}
function keyboard(event: KeyboardEvent) {
  if (
    props.readonly ||
    props.disabled ||
    event.ctrlKey ||
    (event.altKey && event.key !== "ArrowDown") ||
    event.metaKey
  )
    return;
  if (
    ["Enter", " ", "ArrowDown", "ArrowUp", "F4"].includes(event.key) ||
    /^\d$/.test(event.key)
  ) {
    event.preventDefault();
    open();
  }
}
function apply() {
  if (draft.value === (props.modelValue ?? "")) return;
  emit("update:modelValue", draft.value);
  emit("change", draft.value);
}
</script>
<template>
  <input
    ref="field"
    v-bind="$attrs"
    class="confirmed-date-field"
    :type="type"
    :value="modelValue ?? ''"
    :min="min"
    :max="max"
    :step="step"
    :required="required"
    :readonly="readonly"
    :disabled="disabled"
    aria-haspopup="dialog"
    :aria-expanded="opened"
    @click.prevent="open()"
    @keydown="keyboard"
    @input.stop="nativeEdit"
  />
  <SelectionDialog
    v-if="opened && field"
    :anchor="field"
    :title="
      withTime ? '选择日期和时间' : type === 'month' ? '选择月份' : '选择日期'
    "
    :can-confirm="canConfirm"
    @confirm="apply"
    @dismiss="opened = false"
  >
    <CalendarPanel
      v-model="day"
      :month-only="type === 'month'"
      :min="min"
      :max="max"
    />
    <div v-if="withTime" class="clock-fields">
      <label
        >时<select v-model="hour" aria-label="小时">
          <option v-for="h in hours" :key="h">{{ h }}</option>
        </select></label
      >
      <label
        >分<select v-model="minute" aria-label="分钟">
          <option v-for="m in minutes" :key="m">{{ m }}</option>
        </select></label
      >
      <label v-if="withSeconds"
        >秒<select v-model="second" aria-label="秒">
          <option v-for="s in minutes" :key="s">{{ s }}</option>
        </select></label
      >
      <label v-if="withMillis"
        >毫秒<input
          v-model="millis"
          aria-label="毫秒"
          inputmode="numeric"
          maxlength="3"
      /></label>
    </div>
    <p v-if="draft && !inRange" class="range-hint" role="status">
      可选范围{{ min ? "从 " + min.replace("T", " ") : ""
      }}{{ max ? "至 " + max.replace("T", " ") : "" }}
    </p>
    <template #shortcuts>
      <button type="button" @click="day = ''">清除</button>
      <button type="button" @click="edit(nowValue())">
        {{ withTime ? "此刻" : type === "month" ? "本月" : "今天" }}
      </button>
    </template>
  </SelectionDialog>
</template>
<style scoped>
.confirmed-date-field:not(:disabled):not([readonly]) {
  cursor: pointer;
}
.confirmed-date-field::-webkit-calendar-picker-indicator {
  pointer-events: none;
}
.clock-fields {
  display: flex;
  gap: 10px;
  padding: 8px 12px 12px;
}
.clock-fields label {
  display: grid;
  flex: 1;
  min-width: 0;
  gap: 3px;
  font-size: 12px;
  color: var(--text-secondary);
}
.clock-fields select,
.clock-fields input {
  width: 100%;
  min-width: 0;
  padding: 5px;
  font: inherit;
  font-size: 14px;
  color: var(--ink);
  background: var(--surface);
  border: 1px solid var(--line);
  border-radius: 5px;
}
.range-hint {
  margin: 0 12px 10px;
  font-size: 12px;
  color: var(--text-secondary);
}
</style>
