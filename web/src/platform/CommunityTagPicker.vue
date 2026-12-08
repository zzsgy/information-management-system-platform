<script setup lang="ts">
import { computed, ref } from 'vue';
import { channels } from './community';
import { useCommunityTags } from './communityTags';

/** 当前草稿所属分类；父组件在切换分类时清空标签并重新挂载。 */
const props = defineProps<{ channel: string }>();
const chosen = defineModel<string[]>({ required: true });
const { search, items, error, loading, reload } = useCommunityTags(() => props.channel, 8);
/** 自定义标签在发帖成功时随帖子一并保存。 */
const field = ref<HTMLInputElement>();
const message = ref('');
/** 忽略全半角、大小写及前后空白，避免重复选择。 */
function key(name: string) { return name.normalize('NFKC').trim().replace(/\s+/gu, ' ').toLowerCase(); }
const draft = computed(() => search.value.normalize('NFKC').trim().replace(/\s+/gu, ' '));
const selectedKeys = computed(() => new Set(chosen.value.map(key)));
/** 实际使用过的标签优先，再补充当前分类下与输入匹配的建议。 */
const suggestions = computed(() => {
  const defaults = channels.find(item => item.code === props.channel)?.suggestions || [];
  const unique = new Map<string, string>();
  for (const name of [...items.value.map(item => item.name), ...defaults]) {
    const normalized = key(name);
    if (!selectedKeys.value.has(normalized) && !unique.has(normalized) && normalized.includes(key(draft.value))) {
      unique.set(normalized, name);
    }
  }
  return [...unique.values()].slice(0, 8);
});
/** 添加已有名称或自定义名称，达到上限时仍可先移除已选项。 */
function add(name: string) {
  if (!name || chosen.value.length >= 3) return;
  if (name.length > 24) { message.value = '每个标签最多 24 个字符。'; return; }
  if (!/[\p{L}\p{Nd}]/u.test(name) || /[\p{Cc}\p{Cf}]/u.test(name)) { message.value = '标签需包含文字或数字，且不能包含控制字符。'; return; }
  if (selectedKeys.value.has(key(name))) { message.value = '这个标签已经选过了。'; return; }
  const canonical = suggestions.value.find(item => key(item) === key(name)) || name;
  chosen.value = [...chosen.value, canonical]; search.value = ''; message.value = '';
}
/** 输入法选词期间的回车留给输入法，普通回车只向草稿中加入标签。 */
function enter(event: KeyboardEvent) {
  if (event.isComposing) return;
  event.preventDefault(); add(draft.value);
}
defineExpose({ focus: () => field.value?.focus() });
</script>

<template>
  <div class="forum-tag-picker" role="group" aria-label="发布标签（必选）">
    <div class="forum-tag-heading"><strong>标签</strong><small>选 1–3 个</small><span>{{ chosen.length }} / 3</span></div>
    <div v-if="chosen.length" class="forum-tag-chips" aria-label="已选标签">
      <button v-for="name in chosen" :key="name" type="button" class="forum-tag-chip is-chosen" :aria-label="'移除标签 ' + name"
        @click="chosen = chosen.filter(item => item !== name); message = ''"># {{ name }} <span aria-hidden="true">×</span></button>
    </div>
    <div v-if="chosen.length < 3" class="forum-tag-entry">
      <div class="forum-tag-input">
        <input ref="field" v-model="search" type="text" aria-label="查找或输入自定义标签" placeholder="查找或输入自定义标签"
          @input="message = ''" @keydown.enter="enter"/>
        <button type="button" class="forum-tool" :disabled="!draft" @click="add(draft)">添加</button>
      </div>
      <div v-if="suggestions.length" class="forum-tag-chips" aria-label="可选标签">
        <button v-for="name in suggestions" :key="name" type="button" class="forum-tag-chip" @click="add(name)"># {{ name }}</button>
      </div>
    </div>
    <small v-if="error && !loading" role="status">已有标签读取失败。<button type="button" class="forum-text" @click="reload">重试</button></small>
    <small v-if="message" role="alert" class="form-error">{{ message }}</small>
  </div>
</template>
