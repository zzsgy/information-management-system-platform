<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from "vue";
import { ApiError, pageImage } from "./api";

const props = defineProps<{ path: string; count: number; current: number }>();
const emit = defineEmits<{ select: [page: number]; error: [message: string] }>();
// 分组取小图，长文档也不会因为打开侧栏请求整本的数千张图。
const first = ref(1);
const items = computed(() => Array.from({ length: Math.min(8, props.count - first.value + 1) }, (_, i) => first.value + i));
const thumbnails = ref<Record<number, string>>({});
const pending = ref(false);
let active: AbortController | undefined;
watch(() => props.current, page => { first.value = page - ((page - 1) % 8); }, { immediate: true });
function clear() {
  active?.abort();
  for (const url of Object.values(thumbnails.value)) URL.revokeObjectURL(url);
  thumbnails.value = {};
}
async function load() {
  clear();
  const request = active = new AbortController();
  pending.value = true;
  for (const number of items.value) {
    try {
      const blob = await pageImage(`${props.path}/${number}?quality=thumb`, request.signal);
      if (request.signal.aborted) return;
      thumbnails.value[number] = URL.createObjectURL(blob);
    } catch (error) {
      if (request.signal.aborted) return;
      if (error instanceof ApiError && [401, 403, 404].includes(error.status)) {
        emit("error", error.message);
        return;
      }
      // 尚未生成缩略图时仍可直接点击页码，按需取得正文。
    }
  }
  pending.value = false;
}
watch(items, load, { immediate: true });
onUnmounted(clear);
</script>

<template>
  <aside aria-label="页面缩略图">
    <nav>
      <button :disabled="first === 1" aria-label="上一组页面" @click="first -= 8">‹</button>
      <span>{{ first }} – {{ items.at(-1) }}</span>
      <button :disabled="first + 8 > count" aria-label="下一组页面" @click="first += 8">›</button>
    </nav>
    <button v-for="n in items" :key="n" class="thumb" :aria-current="current === n ? 'page' : undefined"
            :aria-label="`跳到第 ${n} 页`" @click="emit('select', n)">
      <img v-if="thumbnails[n]" :src="thumbnails[n]" alt="" />
      <span>{{ n }}</span>
    </button>
    <button v-if="!pending && Object.keys(thumbnails).length < items.length" class="refresh" @click="load">刷新缩略图</button>
  </aside>
</template>
<style scoped>
aside { flex: none; width: clamp(112px, 16vw, 190px); overflow: auto; background: var(--surface);
  border-right: 1px solid var(--line); padding: 0 10px 16px; }
nav { position: sticky; top: 0; display: flex; align-items: center; justify-content: space-between;
  gap: 3px; background: var(--surface); padding: 10px 0; font-size: 12px; }
button { background: none; border: 1px solid transparent; border-radius: 6px; color: var(--ink); cursor: pointer; }
nav button { font-size: 21px; padding: 0 6px; }
button:disabled { opacity: .35; }
.thumb { width: 100%; display: grid; gap: 5px; padding: 8px; margin-bottom: 8px; font-size: 13px; background: var(--surface-muted); }
.thumb:hover, .thumb[aria-current] { border-color: var(--brand); color: var(--brand); background: var(--brand-soft); }
img { width: 100%; max-height: 190px; object-fit: contain; }
.refresh { color: var(--brand); font-size: 12px; width: 100%; }
</style>
