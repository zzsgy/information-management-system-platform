<script setup lang="ts">
import { nextTick, ref } from "vue";
import Icon from "../preview/PlatformIcon.vue";
import {
  maxHomeQuoteLength, maxPersonalQuotes,
  type HomeQuoteMode, type HomeQuotePreferences,
} from "./homeQuotePreferences";

/** 从当前账号的设置复制草稿，交由首页保存并应用服务器确认的结果。 */
const props = defineProps<{
  preferences: HomeQuotePreferences;
  savePreferences: (next: HomeQuotePreferences) => Promise<void>;
}>();
const dialog = ref<HTMLDialogElement>();
const entry = ref<HTMLInputElement>();
const mode = ref<HomeQuoteMode>("online");
const quotes = ref<string[]>([]);
const fixedQuote = ref("");
const candidate = ref("");
const error = ref("");
const saving = ref(false);
const saveError = ref("");
const modes: { value: HomeQuoteMode; label: string }[] = [
  { value: "online", label: "网络随机" },
  { value: "fixed", label: "固定一句" },
  { value: "personal", label: "个人随机" },
  { value: "mixed", label: "网络和个人随机" },
];

/** 每次进入都恢复已保存设置，丢弃上次取消时的临时输入。 */
async function open() {
  // 父组件刚收到服务端结果时，等待这次更新传给子组件后再建立草稿。
  await nextTick();
  if (dialog.value?.open) return;
  mode.value = props.preferences.mode;
  quotes.value = [...props.preferences.personalQuotes];
  fixedQuote.value = props.preferences.fixedQuote;
  candidate.value = error.value = saveError.value = "";
  await nextTick();
  if (dialog.value && !dialog.value.open) dialog.value.showModal();
}
defineExpose({ open });

/** 添加前统一修剪首尾空白，并为超长、重复、超出条数等情况保留原输入。 */
function addQuote(): boolean {
  const text = candidate.value.trim();
  if (!text) error.value = "请输入要添加的句子。";
  else if (text.length > maxHomeQuoteLength) error.value = `每句最多 ${maxHomeQuoteLength} 个字符。`;
  else if (quotes.value.includes(text)) error.value = "这句话已在个人清单中。";
  else if (quotes.value.length >= maxPersonalQuotes) error.value = `最多保存 ${maxPersonalQuotes} 条个人句子。`;
  else {
    quotes.value.push(text);
    if (!fixedQuote.value) fixedQuote.value = text;
    candidate.value = error.value = "";
    return true;
  }
  entry.value?.focus();
  return false;
}

/** 删除固定项后选中剩余的第一句；仍可在保存前另选。 */
function removeQuote(text: string) {
  quotes.value = quotes.value.filter(item => item !== text);
  if (fixedQuote.value === text) fixedQuote.value = quotes.value[0] ?? "";
  error.value = "";
}

/** 同时接纳输入框中尚未添加的句子，避免直接点击保存时丢失文字。 */
async function save() {
  if (saving.value) return;
  saveError.value = "";
  if (candidate.value.trim() && !addQuote()) return;
  if (mode.value !== "online" && !quotes.value.length) {
    error.value = "请先添加一句个人句子，或选择网络随机。";
    entry.value?.focus();
    return;
  }
  saving.value = true;
  try {
    await props.savePreferences({ mode: mode.value, personalQuotes: [...quotes.value], fixedQuote: fixedQuote.value });
    dialog.value?.close();
  } catch (failure) {
    saveError.value = failure instanceof Error ? failure.message : "保存失败，请重试。";
  } finally {
    saving.value = false;
  }
}
</script>

<template>
  <dialog ref="dialog" class="form-dialog flow-dialog quote-settings" aria-labelledby="home-quote-settings-title"
    @cancel="saving && $event.preventDefault()">
    <div class="flow-dialog-shell">
      <header class="flow-dialog-header">
        <span class="flow-dialog-icon" aria-hidden="true"><Icon name="edit" :size="20" /></span>
        <h2 id="home-quote-settings-title">首页词设置</h2>
        <button type="button" class="icon-button" aria-label="关闭首页词设置" :disabled="saving" @click="dialog?.close()">×</button>
      </header>
      <div class="flow-dialog-body" :inert="saving">
        <fieldset class="quote-modes">
          <legend>展示方式</legend>
          <div class="quote-mode-options">
            <label v-for="item in modes" :key="item.value" :class="{ selected: mode === item.value }">
              <input v-model="mode" type="radio" name="home-quote-mode" :value="item.value" @change="error = ''" />
              {{ item.label }}
            </label>
          </div>
        </fieldset>
        <section class="flow-dialog-section quote-library" aria-labelledby="home-quote-library-title">
          <div class="quote-library-heading">
            <h3 id="home-quote-library-title">个人句子</h3><small>{{ quotes.length }} / {{ maxPersonalQuotes }}</small>
          </div>
          <form class="quote-entry" @submit.prevent="addQuote">
            <input ref="entry" v-model="candidate" type="text" aria-label="新句子" :maxlength="maxHomeQuoteLength"
              :placeholder="`输入一句话，最多 ${maxHomeQuoteLength} 个字符`" @input="error = ''" />
            <button type="submit" class="secondary">添加</button>
          </form>
          <p v-if="error" class="form-error" role="alert">{{ error }}</p>
          <p v-if="!quotes.length" class="quote-hint">暂无个人句子</p>
          <template v-else>
            <p v-if="mode === 'fixed'" class="quote-hint">选择要在首页固定展示的句子。</p>
            <ul class="quote-list">
              <li v-for="text in quotes" :key="text">
                <label v-if="mode === 'fixed'">
                  <input v-model="fixedQuote" type="radio" name="fixed-home-quote" :value="text" />
                  <span>{{ text }}</span>
                </label>
                <span v-else>{{ text }}</span>
                <button type="button" class="text-button" :aria-label="`删除「${text}」`" @click="removeQuote(text)">删除</button>
              </li>
            </ul>
          </template>
        </section>
      </div>
      <footer class="flow-dialog-footer">
        <p v-if="saveError" class="form-error quote-save-error" role="alert">{{ saveError }}</p>
        <small class="quote-sync-note">设置随当前账号同步</small>
        <button type="button" class="secondary" :disabled="saving" @click="dialog?.close()">取消</button>
        <button type="button" class="primary" :disabled="saving" @click="save">{{ saving ? "正在保存…" : "保存" }}</button>
      </footer>
    </div>
  </dialog>
</template>

<style scoped>
.quote-settings { --flow-dialog-width: 560px; white-space: normal; }
.quote-modes { min-width: 0; margin: 0; padding: 0; border: 0; }
.quote-modes legend { margin-bottom: 10px; padding: 0; color: var(--ink); font-weight: 600; }
.quote-mode-options { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 8px; }
.quote-mode-options label, .quote-list label {
  display: flex; flex-direction: row; align-items: center; gap: 9px; cursor: pointer;
}
.quote-mode-options label {
  min-height: 40px; padding: 7px 12px; border: 1px solid var(--line); border-radius: var(--radius-control);
}
.quote-mode-options label.selected { border-color: var(--brand); background: var(--brand-soft); }
.quote-settings input[type="radio"]:focus-visible { outline: 2px solid var(--brand); outline-offset: 2px; }
.quote-library-heading, .quote-entry, .quote-list li { display: flex; align-items: center; gap: 10px; }
.quote-library-heading { justify-content: space-between; }
.quote-library-heading h3 { margin: 0; }
.quote-library-heading small, .quote-hint { color: var(--text-secondary); }
.quote-entry input { min-width: 0; flex: 1; }
.quote-entry button, .quote-list button { flex-shrink: 0; }
.quote-list { margin: 0; padding: 0; list-style: none; }
.quote-list li { justify-content: space-between; padding: 6px 0; border-bottom: 1px solid var(--line); }
.quote-list li > :first-child { min-width: 0; overflow-wrap: anywhere; }
.quote-list li:last-child { border-bottom: 0; }
.quote-list .text-button { color: var(--text-secondary); }
.quote-sync-note { margin-inline-end: auto; color: var(--text-secondary); }
.quote-save-error { flex-basis: 100%; margin: 0; }
</style>
