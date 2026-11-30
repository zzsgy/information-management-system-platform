<script setup lang="ts">
import { defineAsyncComponent, onMounted, onUnmounted, ref } from "vue";
import { api } from "./api";
const AnnouncementReader = defineAsyncComponent(() => import("./AnnouncementReader.vue"));

/** 外层只管理提醒，当前业务页面及其表单继续挂载。 */
const current = ref("");
let timer: ReturnType<typeof setInterval>;
let loading = false;
let revision = 0;

async function poll() {
  if (document.hidden || loading) return;
  const version = revision;
  loading = true;
  try {
    const next = await api<{ id: string | null }>("/portal/announcements/pending", {}, false);
    if (version !== revision || document.hidden) return;
    // 员工已主动打开公告时沿用原弹窗，避免同一正文出现两次。
    if (!current.value && document.querySelector("dialog.announcement-reader[open]")) return;
    current.value = next.id ?? "";
  } catch {
    // 网络恢复后继续查询，保留正在阅读的正文。
  } finally {
    loading = false;
  }
}
function closed() {
  revision++;
  current.value = "";
  void poll();
}
onMounted(() => {
  void poll();
  timer = setInterval(poll, 30000);
  document.addEventListener("visibilitychange", poll);
  window.addEventListener("focus", poll);
});
onUnmounted(() => {
  revision++;
  clearInterval(timer);
  document.removeEventListener("visibilitychange", poll);
  window.removeEventListener("focus", poll);
});
</script>

<template>
  <AnnouncementReader v-if="current" :key="current" :id="current" mandatory @close="closed" />
</template>
