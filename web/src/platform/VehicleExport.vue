<script setup lang="ts">
import ConfirmedDateField from "../components/ConfirmedDateField.vue";
import { ref } from "vue";
import OfficeDialog from "./OfficeDialog.vue";
import { localMinute } from "./expenses";
import { requestFetch, responseError } from "./api";
import type { Trip } from "./vehicleFlow";

/** 单张导出使用指定单号，导出区间和分页、当前搜索条件独立。 */
const props = defineProps<{ row?: Trip }>();
const emit = defineEmits<{ close: [] }>();
const today = localMinute().slice(0, 10);
const from = ref(today.slice(0, 8) + "01"),
  to = ref(today);
/** 下载经服务端重新核权的单份 PDF 或批量工作簿。失败时保留筛选日期。 */
async function download() {
  const query = props.row
    ? new URLSearchParams({ id: props.row.id })
    : new URLSearchParams({ from: from.value, to: to.value });
  const response = await requestFetch("/api/v1/office/trip-export?" + query, {
    credentials: "same-origin",
    cache: "no-store",
    headers: { "X-Request-Id": crypto.randomUUID() },
  });
  if (
    !response.ok ||
    !response.headers
      .get("content-type")
      ?.includes(props.row ? "application/pdf" : "spreadsheetml")
  )
    throw await responseError(response, "导出未完成，请重试");
  const a = document.createElement("a");
  a.href = URL.createObjectURL(await response.blob());
  a.download = props.row
    ? "百林科（兰州）派车单-" + (props.row.dispatchNo || "待派车") + ".pdf"
    : "用车记录-" + from.value + "至" + to.value + ".xlsx";
  a.click();
  window.setTimeout(() => URL.revokeObjectURL(a.href), 30000);
}
</script>
<template>
  <OfficeDialog
    :title="row ? '导出用车单' : '批量导出用车记录'"
    :action="row ? '导出 PDF' : '导出 Excel'"
    :save="download"
    @saved="emit('close')"
    @close="emit('close')"
  >
    <div v-if="row" class="office-note">
      {{ row.rider || row.applicant }} · {{ row.destination }}<br />导出 A4
      派车单（PDF），包含有权查看的行程信息、费用及办理记录。
    </div>
    <template v-else>
      <div class="flow-dialog-fields">
        <label
          >计划出发起始日期<ConfirmedDateField
            time-zone="Asia/Shanghai"
            type="date"
            required
            v-model="from"
            :max="to"
        /></label>
        <label
          >计划出发结束日期<ConfirmedDateField
            time-zone="Asia/Shanghai"
            type="date"
            required
            v-model="to"
            :min="from"
        /></label>
      </div>
      <small
        >按北京时间统计，包含起止当天。导出期间内所有有权查看的用车单，每单一行，不受当前列表筛选或页码限制。</small
      >
    </template>
  </OfficeDialog>
</template>
