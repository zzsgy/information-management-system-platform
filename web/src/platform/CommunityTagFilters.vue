<script setup lang="ts">
import { computed, ref } from 'vue';
import type { CommunityTag } from './community';
import { useCommunityTags } from './communityTags';

/** 父级按分类重置筛选，单个标签可与实名、匿名及关键词条件组合。 */
const props = defineProps<{ channel: string; selected: CommunityTag | null }>();
const emit = defineEmits<{ select: [tag: CommunityTag | null] }>();
const expanded = ref(false);
const { items, search, loading, error, reload, page, maxPage } = useCommunityTags(() => props.channel, 18);
/** 折叠时展示使用最多的标签，始终保留当前筛选，便于辨认与取消。 */
const shown = computed(() => {
  const list = expanded.value ? items.value : items.value.slice(0, 5);
  if (props.selected && !list.some(item => item.id === props.selected?.id)) return [props.selected, ...list];
  return list;
});
function toggleDirectory() {
  expanded.value = !expanded.value;
  if (!expanded.value) { search.value = ''; page.value = 1; }
}
</script>

<template>
  <section class="forum-tag-filters" aria-label="按分类标签筛选">
    <div class="forum-tag-heading"><strong>{{ expanded ? '分类标签' : '热门标签' }}</strong>
      <button type="button" class="forum-text" :aria-expanded="expanded" @click="toggleDirectory">{{ expanded ? '收起' : '全部标签' }}</button>
    </div>
    <input v-if="expanded" v-model="search" type="search" maxlength="24" placeholder="搜索此分类的标签" aria-label="搜索此分类的标签" />
    <div class="forum-tag-chips">
      <button type="button" class="forum-tag-chip" :aria-pressed="!selected" @click="emit('select', null)">不限标签</button>
      <button v-for="item in shown" :key="item.id" type="button" class="forum-tag-chip" :aria-pressed="selected?.id === item.id"
        @click="emit('select', selected?.id === item.id ? null : item)"># {{ item.name }} <small>{{ item.count }}</small></button>
    </div>
    <small v-if="loading" role="status" class="forum-muted">正在读取标签…</small>
    <small v-else-if="error" role="alert" class="form-error">{{ error }} <button class="forum-text" type="button" @click="reload">重试</button></small>
    <small v-else-if="!items.length" class="forum-muted">{{ search ? '没有找到匹配的标签。' : '此分类暂无公开标签。' }}</small>
    <div v-if="expanded && maxPage > 1" class="forum-pager">
      <button type="button" class="forum-text" :disabled="page <= 1" @click="page--">上一页</button>
      <small>{{ page }} / {{ maxPage }}</small>
      <button type="button" class="forum-text" :disabled="page >= maxPage" @click="page++">下一页</button>
    </div>
  </section>
</template>
