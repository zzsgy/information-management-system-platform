<script setup lang="ts">
import { ref, watch } from "vue";
import { api, query } from "./api";
import Icon from "../preview/PlatformIcon.vue";

/** 选择器只返回当前业务可见的身份摘要，不读取党员名册详情。 */
interface Person {
  name: string;
  employeeNo: string;
  memberId?: string;
  department?: string;
}
const props = defineProps<{
  scope: "members" | "development" | "branch" | "driver";
  label: string;
}>();
const emit = defineEmits<{ select: [person: Person] }>();
const open = ref(false),
  keyword = ref(""),
  page = ref(1),
  error = ref(""),
  busy = ref(false);
const rows = ref<Person[]>([]),
  more = ref(false);
/** 搜索切页先取消旧请求，防止匹配到已过期的姓名。 */
watch([open, keyword, page], ([visible, text, p], _, cleanup) => {
  if (!visible) return;
  const controller = new AbortController();
  busy.value = true;
  error.value = "";
  rows.value = [];
  more.value = false;
  const timer = window.setTimeout(async () => {
    try {
      const data = await api<{ items: Person[]; hasNext: boolean }>(
        "/office/candidates?" +
          query({ scope: props.scope, keyword: text.trim(), page: p }),
        { signal: controller.signal },
      );
      if (!controller.signal.aborted) {
        rows.value = data.items;
        more.value = data.hasNext;
      }
    } catch (e) {
      if (!controller.signal.aborted) error.value = (e as Error).message;
    } finally {
      if (!controller.signal.aborted) busy.value = false;
    }
  }, 150);
  cleanup(() => {
    window.clearTimeout(timer);
    controller.abort();
  });
});
</script>
<template>
  <div class="org-select">
    <button
      class="secondary"
      type="button"
      :aria-expanded="open"
      @click="
        open = !open;
        keyword = '';
        page = 1;
      "
    >
      <Icon name="people" :size="16" />{{ open ? "收起名单" : label }}
    </button>
    <div v-if="open" class="org-results">
      <input
        type="search"
        aria-label="搜索姓名或工号"
        placeholder="搜索姓名或工号"
        maxlength="80"
        v-model="keyword"
        @input="page = 1"
        @keydown.enter.prevent
      />
      <p v-if="error || busy || !rows.length" role="status">
        {{ error || (busy ? "正在查询…" : "暂无匹配人员") }}
      </p>
      <button
        type="button"
        v-for="r in rows"
        :key="r.employeeNo"
        @click="
          emit('select', r);
          open = false;
        "
      >
        <strong>{{ r.name }}</strong
        ><span>{{ r.employeeNo }}</span
        ><small>{{ r.department }}</small>
      </button>
      <footer v-if="more || page > 1">
        <button
          type="button"
          class="text-button"
          :disabled="busy || page === 1"
          @click="page--"
        >
          上一页</button
        >第 {{ page }} 页<button
          type="button"
          class="text-button"
          :disabled="!more"
          @click="page++"
        >
          下一页
        </button>
      </footer>
    </div>
  </div>
</template>
<style scoped>
.org-select {
  grid-column: 1/-1;
  min-width: 0;
}
.org-select button {
  display: flex;
  align-items: center;
  gap: 8px;
}
.org-results {
  margin-top: 8px;
  padding: 12px;
  background: var(--surface-muted);
  border-radius: 12px;
}
.org-results input {
  width: 100%;
  margin-bottom: 6px;
}
.org-results > button {
  width: 100%;
  flex-wrap: wrap;
  border: none;
  background: none;
  color: var(--ink);
  border-radius: 6px;
  padding: 9px 10px;
  overflow-wrap: anywhere;
}
.org-results > button:hover,
.org-results > button:focus-visible {
  background: var(--brand-soft);
  color: var(--brand);
}
.org-results span,
.org-results small {
  color: var(--text-secondary);
  font-size: 13px;
}
.org-results small {
  margin-left: auto;
}
.org-results footer {
  display: flex;
  align-items: center;
  gap: 12px;
  justify-content: center;
}
</style>
