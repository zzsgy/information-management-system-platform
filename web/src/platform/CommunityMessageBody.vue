<script setup lang="ts">
import { computed } from 'vue';
import CommunitySticker from './CommunitySticker.vue';
import CommunityAnimatedEmoji from './CommunityAnimatedEmoji.vue';
import { splitStickerText } from './communityStickers';

/** Vue 转义普通正文，只有目录匹配的标记和字符才显示为平台动效。 */
const props = defineProps<{ body: string }>();
const parts = computed(() => splitStickerText(props.body));
</script>
<template>
  <p>
    <template v-for="(part, index) in parts" :key="index">
      <CommunitySticker v-if="part.sticker" :sticker="part.sticker"/>
      <CommunityAnimatedEmoji v-else-if="part.emoji" :symbol="part.emoji"/>
      <template v-else>{{ part.text }}</template>
    </template>
  </p>
</template>
