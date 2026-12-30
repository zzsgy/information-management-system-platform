<script setup lang="ts">
import { ref } from "vue";
import OfficeDialog from "./OfficeDialog.vue";
import { saveOffice } from "./office";
/** 二次确认明确区分行程、车辆和费用的联动范围，提交时仍检查版本。 */
const props = defineProps<{
  section: "trips" | "vehicles" | "car-costs";
  row: { id: string; version: number };
  label: string;
}>();
defineEmits<{ saved: [] }>();
const visible = ref(false);
const warnings = {
  trips:
    "移除后关闭待办，关联费用从统计中扣除，保留历史办理记录。已出车的行程须先登记回厂。",
  vehicles:
    "该车辆将退出台账和调度。已完成的行程和历史费用保留。有未完成行程时无法移除。",
  "car-costs": "该笔支出会从行程、保养记录及费用统计中移除。",
};
function remove() {
  return saveOffice(
    "/office/" + props.section + "/" + props.row.id + "/remove",
    { version: props.row.version },
  );
}
</script>
<template>
  <button
    class="text-button"
    type="button"
    :aria-label="'移除' + label"
    style="color: var(--danger)"
    @click="visible = true"
  >
    移除
  </button>
  <Teleport to="body">
    <OfficeDialog
      v-if="visible"
      title="确认移除"
      action="确认移除"
      :save="remove"
      @close="visible = false"
      @saved="
        visible = false;
        $emit('saved');
      "
    >
      <strong>{{ label }}</strong>
      <p>{{ warnings[section] }}</p>
    </OfficeDialog>
  </Teleport>
</template>
