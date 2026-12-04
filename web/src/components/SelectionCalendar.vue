<script setup lang="ts">
import { ElDatePickerPanel } from "element-plus/es/components/date-picker-panel/index";
import { ElConfigProvider } from "element-plus/es/components/config-provider/index";
import zhCn from "element-plus/es/locale/lang/zh-cn";
import "dayjs/locale/zh-cn";
import "element-plus/es/components/date-picker-panel/style/css";

const props = defineProps<{ monthOnly: boolean; min?: string; max?: string }>();
const day = defineModel<string>({ required: true });
/** 边界按字段的日历单位判断；日期时间的同日时分另在确定时核对。 */
function disabledDate(date: Date) {
  const month =
    date.getFullYear() + "-" + String(date.getMonth() + 1).padStart(2, "0");
  const value = props.monthOnly
    ? month
    : month + "-" + String(date.getDate()).padStart(2, "0");
  return !!(
    (props.min && value < props.min.slice(0, value.length)) ||
    (props.max && value > props.max.slice(0, value.length))
  );
}
</script>
<template>
  <ElConfigProvider :locale="zhCn">
    <ElDatePickerPanel
      v-model="day"
      class="selection-calendar"
      :type="monthOnly ? 'month' : 'date'"
      :value-format="monthOnly ? 'YYYY-MM' : 'YYYY-MM-DD'"
      :disabled-date="disabledDate"
      :show-footer="false"
      :border="false"
    />
  </ElConfigProvider>
</template>
<style scoped>
.selection-calendar {
  width: 100%;
  max-width: 100%;
  --el-color-primary: var(--brand);
  --el-bg-color: var(--surface);
}
.selection-calendar :deep(.el-picker-panel__content) {
  width: auto;
}
</style>
