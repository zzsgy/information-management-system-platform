<script setup lang="ts">
import { onMounted, ref, useTemplateRef } from "vue";
import Icon from "../preview/PlatformIcon.vue";
import ListFilters from "./ListFilters.vue";
import { api, dateTime, query, type Page } from "./api";
import type { MeetingCreationSettings, MeetingCreationSource } from "./meeting";

const props = defineProps<{ initialPage: Page<MeetingCreationSource> }>();
const emit = defineEmits<{ choose: [settings?: MeetingCreationSettings] }>();
const dialog = useTemplateRef<HTMLDialogElement>("sourceDialog");
const results = ref(props.initialPage);
/** 分页沿用已查询的会议名称，输入框草稿由筛选组件管理。 */
const subject = ref("");
const selected = ref("");
const busy = ref(false);
const error = ref("");

onMounted(() => dialog.value?.showModal());

/** 搜索或翻页成功后，重新由发起人明确选择来源。 */
async function loadPage(page: number, filter = subject.value) {
  if (busy.value) return;
  error.value = "";
  busy.value = true;
  try {
    results.value = await api<Page<MeetingCreationSource>>("/meetings/creation-sources?" + query({ page, subject: filter }));
    subject.value = filter;
    selected.value = "";
  } catch (e) {
    error.value = (e as Error).message;
  } finally {
    busy.value = false;
  }
}

/** 只有确认后才取所选会议的完整配置，加载失败时保留当前选择。 */
async function reuseSelected() {
  if (!selected.value || busy.value) return;
  error.value = "";
  busy.value = true;
  try {
    emit("choose", await api<MeetingCreationSettings>(`/meetings/${selected.value}/creation-settings`));
  } catch (e) {
    error.value = (e as Error).message;
  } finally {
    busy.value = false;
  }
}
</script>

<template>
  <dialog ref="sourceDialog" class="form-dialog flow-dialog" aria-labelledby="meeting-creation-source-title"
    @cancel.prevent="!busy && emit('choose')">
    <div class="flow-dialog-shell">
      <header class="flow-dialog-header">
        <span class="flow-dialog-icon" aria-hidden="true"><Icon name="calendar" :size="22" /></span>
        <h2 id="meeting-creation-source-title">选择要沿用的会议配置</h2>
      </header>
      <div class="flow-dialog-body">
        <p class="source-note">可选择你发起过的会议。沿用后仍可修改各项配置，会议时间请重新选择。</p>
        <ListFilters :fields="[{ key: 'subject', label: '会议名称', placeholder: '搜索会议名称' }]"
          :busy="busy" @apply="loadPage(1, $event.subject)" />
        <fieldset v-if="results.items.length" class="source-list" aria-label="可沿用的会议" :disabled="busy">
          <label v-for="meeting in results.items" :key="meeting.id" class="source-option">
            <input v-model="selected" type="radio" name="meeting-creation-source" :value="meeting.id" />
            <span>
              <strong>{{ meeting.subject }}</strong>
              <small>{{ dateTime(meeting.startsAt) }} · {{ meeting.kind === "WEEKLY" ? "周会" : "普通会议" }}</small>
            </span>
          </label>
        </fieldset>
        <p v-else class="source-note" role="status">没有找到匹配的会议。</p>
        <nav v-if="results.page > 1 || results.hasNext" class="list-pagination source-pagination" aria-label="历史会议分页">
          <button type="button" class="secondary" :disabled="busy || results.page <= 1" @click="loadPage(results.page - 1)">上一页</button>
          <span>第 {{ results.page }} 页</span>
          <button type="button" class="secondary" :disabled="busy || !results.hasNext" @click="loadPage(results.page + 1)">下一页</button>
        </nav>
        <p v-if="error" class="form-error" role="alert">{{ error }}</p>
      </div>
      <footer class="flow-dialog-footer">
        <button type="button" class="secondary" :disabled="busy" @click="emit('choose')">从空白开始</button>
        <button type="button" class="primary" :disabled="busy || !selected" @click="reuseSelected">沿用所选会议配置</button>
      </footer>
    </div>
  </dialog>
</template>

<style scoped>
.source-note {
  margin: 0;
  color: var(--muted);
}
.source-list {
  display: grid;
  min-width: 0;
  margin: 0;
  padding: 0;
  border: 1px solid var(--line);
  border-radius: 8px;
  overflow: hidden;
}
.source-list .source-option {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 10px 12px;
  cursor: pointer;
  overflow-wrap: anywhere;
}
.source-option + .source-option {
  border-top: 1px solid var(--line);
}
.source-option:has(input:checked),
.source-option:focus-within {
  background: var(--brand-soft);
}
.source-option input {
  flex: 0 0 auto;
  width: auto;
  margin: 0;
}
.source-option small {
  display: block;
  color: var(--muted);
}
.source-pagination {
  justify-content: flex-end;
}
</style>
