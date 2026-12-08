<script setup lang="ts">
import { computed } from 'vue';
import CommunitySticker from './CommunitySticker.vue';
import { splitStickerText } from './communityStickers';

/** Vue 转义普通正文，只有目录匹配的标记才渲染为本地插画。 */
const props = defineProps<{ body: string }>();
const parts = computed(() => splitStickerText(props.body));
</script>
<template><p><template v-for="(part, index) in parts" :key="index"><CommunitySticker v-if="part.sticker" :sticker="part.sticker"/><template v-else>{{ part.text }}</template></template></p></template>
