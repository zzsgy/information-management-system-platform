<script setup lang="ts">
import { ref, watch } from "vue";
import { api } from "./api";
import type { HomeQuotePreferences } from "./homeQuotePreferences";

/** 账号变化时独立抽取；偏好尚未读回时不请求公共诗句。 */
const props = defineProps<{ preferences: HomeQuotePreferences | null; userId: string }>();
interface Quote {
  text: string;
  source: string;
}
const current = ref<Quote | null>(null);
const classics: Quote[] = [
  { text: "长风破浪会有时，直挂云帆济沧海。", source: "李白《行路难·其一》" },
  { text: "欲穷千里目，更上一层楼。", source: "王之涣《登鹳雀楼》" },
  { text: "会当凌绝顶，一览众山小。", source: "杜甫《望岳》" },
];

/** 有其他候选时避开上一条；只有一句时始终保留这一句。 */
function pick(choices: Quote[], previous: string | null): Quote {
  const others = choices.filter(item => quoteMarker(item.text) !== previous);
  const pool = others.length ? others : choices;
  return pool[Math.floor(Math.random() * pool.length)];
}

/** 同一句可能同时出现在个人和公共清单，仅保存数字指纹用于跨来源去重。 */
function quoteMarker(text: string): string {
  let hash = 0;
  for (let i = 0; i < text.length; i++) hash = Math.imul(hash, 31) + text.charCodeAt(i);
  return (hash >>> 0).toString(16);
}

/** 通过本平台读取公共诗句与出处，未取回时由所选模式决定回退内容。 */
async function fetchQuote(signal: AbortSignal): Promise<Quote | null> {
  try {
    const quote = await api<Quote | null>("/portal/home/quote", { signal }, false);
    if (quote?.text && quote.source) return quote;
  } catch { /* 诗句服务不可用不影响工作台。 */ }
  return null;
}

/** 每次有效的账号或偏好变更只应用本次选择，卸载或切换后放弃旧请求。 */
watch([() => props.userId, () => props.preferences], async ([userId, prefs], _, onCleanup) => {
  if (!userId) { current.value = null; return; }
  const key = `ims-home-quote-last:${userId}`;
  let previous: string | null = null;
  try { previous = sessionStorage.getItem(key); } catch { /* 存储受限时仍可随机展示。 */ }
  // 偏好或诗句暂未返回时只展示公共经典，保留上一条实际结果的去重标识。
  const fallback = classics.find(item => item.text === current.value?.text && quoteMarker(item.text) !== previous)
    ?? pick(classics, previous);
  current.value = fallback;
  if (!prefs) return;
  const controller = new AbortController();
  onCleanup(() => controller.abort());
  const personal = prefs.personalQuotes.map(text => ({ text, source: "" }));
  let choice: Quote | null = null;
  if (prefs.mode === "fixed") {
    choice = personal.find(item => item.text === prefs.fixedQuote) ?? personal[0] ?? null;
  } else if (prefs.mode === "personal") {
    if (personal.length) choice = pick(personal, previous);
  } else {
    const fromList = prefs.mode === "mixed" && personal.some(item => quoteMarker(item.text) !== previous) && Math.random() < 0.5;
    if (fromList) {
      choice = pick(personal, previous);
    } else {
      choice = await fetchQuote(controller.signal);
      if (controller.signal.aborted) return;
      // 公共接口可能连续返回同一条缓存，直接从允许的备用来源选取其他内容。
      if (choice && quoteMarker(choice.text) === previous) choice = null;
      if (!choice && prefs.mode === "mixed" && personal.length) choice = pick(personal, previous);
    }
  }
  if (controller.signal.aborted) return;
  choice ??= fallback;
  current.value = choice;
  try { sessionStorage.setItem(key, quoteMarker(choice.text)); } catch { /* 展示不依赖浏览器存储。 */ }
}, { immediate: true });
</script>

<template>
  <figure v-if="current" class="home-quote" aria-label="首页词">
    <blockquote>{{ current.text }}</blockquote>
    <figcaption v-if="current.source">{{ current.source }}</figcaption>
  </figure>
</template>

<style scoped>
.home-quote {
  flex: 0 1 auto;
  min-width: 0;
  max-width: min(52%, 40rem);
  margin: 0 0 0 auto;
  overflow-wrap: anywhere;
  text-align: end;
}
.home-quote blockquote {
  margin: 0;
  color: var(--ink);
  font-size: clamp(16px, 1.32cqw, 20px);
  text-wrap: pretty;
  font-weight: 500;
  line-height: 1.55;
}
.home-quote figcaption {
  margin-top: 6px;
  color: var(--text-secondary);
  font-size: clamp(13px, 1cqw, 15px);
  line-height: 1.4;
}
@container workspace (max-width: 42rem) {
  .home-quote {
    flex-basis: 100%;
    max-width: none;
    margin-inline: 0;
    text-align: start;
  }
}
</style>
