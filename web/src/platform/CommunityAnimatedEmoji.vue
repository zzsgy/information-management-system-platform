<script setup lang="ts">
import { communityEmoji } from './communityEmoji';
import { vMotionVisible } from './communityMotionVisible';
import './communityMotion.css';

/** Unicode 原符号仍可复制；图形动效只改变当前显示姿态。 */
defineProps<{ symbol: string }>();
/** 每个内置表情使用与含义对应的动作；手势、面部与物品可以共享节奏。 */
const motions: Record<string, string> = {
  '🍉': 'munch', '😂': 'laugh', '👀': 'peek', '🔥': 'breathe', '👍': 'nod', '🤫': 'tilt', '🍋': 'tilt', '🎉': 'hop',
  '😊': 'nod', '🤔': 'tilt', '🥳': 'hop', '🙌': 'wave', '😍': 'heart', '😎': 'tilt', '🤩': 'heart', '😅': 'laugh',
  '🤣': 'laugh', '🥹': 'heart', '😮': 'hop', '🤝': 'wave', '👏': 'munch', '💪': 'heart', '🙏': 'bow', '👌': 'nod',
  '💡': 'tilt', '🎯': 'dash', '🏆': 'hop', '⭐': 'wave', '🌱': 'breathe', '☕': 'float', '🍰': 'breathe', '🚀': 'lift',
};
</script>
<template>
  <span v-motion-visible role="img" :aria-label="communityEmoji[symbol] || symbol" class="community-animated-emoji community-motion"
    :class="'motion-' + motions[symbol]">{{ symbol }}</span>
</template>
<style scoped>
.community-animated-emoji { display: inline-block; vertical-align: baseline; line-height: 1; }
</style>
