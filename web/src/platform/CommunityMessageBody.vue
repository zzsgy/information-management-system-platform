<script setup lang="ts">
import { computed } from 'vue';
import CommunitySticker from './CommunitySticker.vue';
import CommunityAnimatedEmoji from './CommunityAnimatedEmoji.vue';
import { communityStickers, splitStickerText } from './communityStickers';

/** Vue 转义普通正文，只有目录匹配的标记和字符才显示为平台动效。 */
const props = defineProps<{ body: string; compact?: boolean }>();
const parts = computed(() => {
  // 旧系统生成的标题可能在贴纸标记中间截断，摘要仅展示完整贴纸。
  let text = props.body;
  if (props.compact) {
    const start = text.lastIndexOf('[');
    if (start >= 0 && text.length - start > 1 && communityStickers.some(s => s.token.startsWith(text.slice(start)) && s.token !== text.slice(start))) {
      text = text.slice(0, start) + '…';
    }
  }
  return splitStickerText(text);
});
</script>
<template>
  <component :is="compact ? 'span' : 'p'" :class="{ 'compact-message': compact }">
    <template v-for="(part, index) in parts" :key="index">
      <CommunitySticker v-if="part.sticker" :sticker="part.sticker"/>
      <CommunityAnimatedEmoji v-else-if="part.emoji" :symbol="part.emoji"/>
      <template v-else>{{ part.text }}</template>
    </template>
  </component>
</template>

<style scoped>
/* 列表中的图案随字号缩放；辅助技术仍可读到贴纸名称。 */
.compact-message :deep(.community-sticker) { width:1.85em; vertical-align:middle; }
.compact-message :deep(.sticker-caption) { display:none; }
</style>
