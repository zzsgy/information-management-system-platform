<script setup lang="ts">
import { onMounted, ref } from "vue";

defineProps<{ busy: boolean }>();
const reason = defineModel<string>({ required: true });
const selection = ref("误上传");
onMounted(() => { reason.value = selection.value; });
</script>

<template>
  <p>文件将移入回收站，保留 30 天，期间可以恢复。系统会记录删除人、时间和原因。</p>
  <label>删除原因
    <select v-model="selection" :disabled="busy" @change="reason = selection === '其他' ? '' : selection">
      <option>误上传</option>
      <option>文件过期</option>
      <option>重复上传</option>
      <option>其他</option>
    </select>
  </label>
  <label v-if="selection === '其他'">请填写删除原因
    <textarea v-model.trim="reason" required maxlength="1000" rows="2" :disabled="busy" />
  </label>
</template>
