<script setup lang="ts">
import { onMounted, onUnmounted, ref } from "vue";
import { api } from "./api";
import Icon from "../preview/PlatformIcon.vue";
import { hasReadership, type Announcement } from "./portal";
import AnnouncementLetter from "./AnnouncementLetter.vue";
import AnnouncementReadership from "./AnnouncementReadership.vue";

const props = defineProps<{ id: string; mandatory?: boolean }>();
const emit = defineEmits<{ close: [] }>();
/** 普通阅读是独立页面，系统主动提醒使用全屏原生对话框，保留被覆盖的工作表单。 */
const container = ref<HTMLElement | null>(null);
const fromHome = history.state?.announcementFrom === "home";
const item = ref<Announcement | null>(null);
const error = ref("");
const confirming = ref(false);
const readership = ref(false);
/** 详情请求按最新一次返回结果展示，撤下后不允许旧请求回填正文。 */
let revision = 0;
let refreshTimer: ReturnType<typeof setInterval>;

/** 定时和窗口回焦只重验可见性，公告撤下后清除正文和阅读名单。 */
async function load(activity: boolean) {
  const current = ++revision;
  try {
    const data = await api<Announcement>(`/portal/announcements/${encodeURIComponent(props.id)}`, {}, activity);
    if (current !== revision) return;
    item.value = data;
    error.value = "";
  } catch (failure) {
    if (current !== revision) return;
    item.value = null;
    readership.value = false;
    error.value = (failure as Error).message;
  }
}
function refresh() {
  void load(false);
}
async function confirmRead() {
  if (confirming.value || !item.value) return;
  confirming.value = true;
  error.value = "";
  try {
    await api(`/portal/announcements/${encodeURIComponent(props.id)}/confirm-read?version=${item.value.rowVersion}`, { method: "POST" });
    window.dispatchEvent(new CustomEvent("announcement-confirmed", { detail: props.id }));
    if (container.value) emit("close");
  } catch (failure) {
    error.value = (failure as Error).message;
  } finally {
    confirming.value = false;
  }
}
onMounted(() => {
  if (container.value instanceof HTMLDialogElement) container.value.showModal();
  void load(!props.mandatory);
  refreshTimer = setInterval(refresh, 30000);
  window.addEventListener("focus", refresh);
});
onUnmounted(() => {
  revision++;
  clearInterval(refreshTimer);
  window.removeEventListener("focus", refresh);
});
</script>

<template>
  <component :is="mandatory ? 'dialog' : 'section'" ref="container" class="announcement-reader"
    aria-label="公告详情" @cancel.prevent>
    <div class="announcement-page">
      <header class="announcement-tools">
        <button v-if="!mandatory" type="button" class="text-button announcement-back" :disabled="confirming" @click="emit('close')">
          <Icon name="chevron" :size="16" />{{ fromHome ? "返回首页" : "返回公告列表" }}
        </button>
        <strong v-else><Icon name="bell" :size="18" />通知公告</strong>
        <button v-if="item?.isCreator && hasReadership(item)" type="button" class="secondary" @click="readership = true">阅读统计</button>
      </header>
      <AnnouncementLetter v-if="item" :item="item" />
      <p v-else-if="!error" role="status" class="muted">正在加载公告…</p>
      <p v-if="error" role="alert" class="form-error">{{ error }}</p>
      <footer v-if="item || error" class="announcement-tools">
        <button v-if="item?.canConfirmRead" type="button" class="primary" :disabled="confirming" @click="confirmRead">{{ item.signatureRequired ? "我已阅读并签收" : mandatory ? "我已阅读并关闭" : "我已阅读" }}</button>
        <button v-else-if="!item" type="button" class="secondary" @click="refresh">重新加载</button>
        <button v-else type="button" class="secondary" @click="emit('close')">{{ mandatory ? "关闭" : fromHome ? "返回首页" : "返回公告列表" }}</button>
      </footer>
    </div>
    <AnnouncementReadership v-if="readership && item" :announcement="item" @close="readership = false" />
  </component>
</template>

<style scoped>
.announcement-page {
  width: min(100%, 1120px);
  margin-inline: auto;
}
.announcement-tools, .announcement-tools strong {
  display: flex;
  align-items: center;
  gap: 8px;
}
header.announcement-tools {
  justify-content: space-between;
  margin-bottom: 14px;
}
footer.announcement-tools {
  justify-content: center;
  padding-block: 20px;
}
footer.announcement-tools button { min-width: 124px; }
/* 强制提醒占满整个视口，仅保留一层页面滚动，关闭后恢复原业务界面。 */
dialog.announcement-reader {
  inset: 0;
  width: 100%;
  max-width: none;
  height: 100dvh;
  max-height: none;
  margin: 0;
  padding: clamp(12px, 2.5vw, 36px);
  border: 0;
  background: var(--surface-muted);
  color: var(--ink);
  overflow: auto;
  overscroll-behavior: contain;
}
</style>
