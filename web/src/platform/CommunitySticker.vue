<script setup lang="ts">
import { communityStickers } from './communityStickers';

/** 同一套插画在表情面板、已发布正文和管理预览中使用一致的短句。 */
defineProps<{ sticker: (typeof communityStickers)[number] }>();
</script>
<template>
  <span class="community-sticker" role="img" :aria-label="'贴纸：' + sticker.label">
    <span class="sticker-art" aria-hidden="true" :class="'pose-' + sticker.index"></span>
    <span class="sticker-caption" aria-hidden="true">{{ sticker.label }}</span>
  </span>
</template>
<style scoped>
.community-sticker { display: inline-flex; flex-direction: column; align-items: center; justify-content: center; vertical-align: middle; width: 4.6rem; max-width: 100%; white-space: nowrap; line-height: 1; }
.sticker-art { display: block; width: 100%; aspect-ratio: 1; background: url('./assets/community-sprouts.webp') 0 0 / 400% 200% no-repeat; }
.pose-1,.pose-5 { background-position-x: 33.333333%; }
.pose-2,.pose-6 { background-position-x: 66.666667%; }
.pose-3,.pose-7 { background-position-x: 100%; }
.pose-4,.pose-5,.pose-6,.pose-7 { background-position-y: 100%; }
.sticker-caption { display: inline-block; padding: .16em .53em .2em; border-radius: .65em; color: #205852; background: #e4f5e9; font-size: .74rem; line-height: 1.15; font-weight: 750; letter-spacing: .04em; }
</style>
