<script setup lang="ts">
import { computed } from 'vue';
import type { CommunityStickerItem } from './communityStickers';
import { vMotionVisible } from './communityMotionVisible';
import './communityMotion.css';

/** 贴纸包含所属图集与组内序号，员工发言及审核预览共用同一幅图。 */
const props = defineProps<{ sticker: CommunityStickerItem }>();
/** 各组动作按图集排布，方向与灵狮的表情、手势及短句呼应。 */
const motions = {
  daily: ['wave', 'nod', 'bow', 'heart', 'hop', 'breathe'],
  funny: ['munch', 'peek', 'laugh', 'munch', 'dash', 'freeze'],
  abstract: ['spin', 'float', 'zigzag', 'tilt', 'lift', 'flatten'],
  sprouts: ['munch', 'hop', 'tilt', 'heart', 'nod', 'breathe', 'hop', 'peek'],
};
/** 灵狮每行是同一张贴纸的 A/B 帧，芽芽沿用四列两行的原图集。 */
const framePosition = computed(() => {
  const { index, pack } = props.sticker;
  return pack === 'sprouts'
    ? { backgroundPositionX: (index % 4) * 100 / 3 + '%', backgroundPositionY: Math.floor(index / 4) * 100 + '%' }
    : { backgroundPositionY: index * 20 + '%' };
});
</script>
<template>
  <span v-motion-visible class="community-sticker" :data-pack="sticker.pack" role="img"
    :aria-label="(sticker.pack === 'sprouts' ? '贴纸：' : '灵狮贴纸：') + sticker.label">
    <span aria-hidden="true" class="community-motion" :class="'motion-' + motions[sticker.pack][sticker.index]">
      <span class="sticker-art" :style="framePosition"></span>
    </span>
    <span class="sticker-caption" :class="{ 'long-caption': sticker.label.length > 4 }" aria-hidden="true">{{ sticker.label }}</span>
  </span>
</template>
<style scoped>
.community-sticker { display: inline-flex; flex-direction: column; align-items: center; justify-content: center; vertical-align: middle; width: 4.6rem; max-width: 100%; line-height: 1; container-type: inline-size; --caption-ink: #205852; --caption-bg: #e4f5e9; }
.community-sticker[data-pack=daily] { --sheet: url('./assets/linker-daily.webp'); --caption-ink: #195a58; --caption-bg: #dcf2eb; }
.community-sticker[data-pack=funny] { --sheet: url('./assets/linker-funny.webp'); --caption-ink: #70461e; --caption-bg: #fceacd; }
.community-sticker[data-pack=abstract] { --sheet: url('./assets/linker-surreal.webp'); --caption-ink: #574474; --caption-bg: #efe7fa; }
.community-sticker[data-pack=sprouts] { --sheet: url('./assets/community-sprouts.webp'); }
.community-sticker .community-motion { display: block; width: 100%; }
.sticker-art { display: block; width: 100%; aspect-ratio: 1; background: var(--sheet) 0 0 / 200% 600% no-repeat; }
[data-pack=sprouts] .sticker-art { background-size: 400% 200%; }
.sticker-caption { display: block; box-sizing: border-box; max-width: 100%; white-space: nowrap; padding: .14em .44em .18em; border-radius: .65em; color: var(--caption-ink); background: var(--caption-bg); font-size: clamp(.58rem, 17cqi, .76rem); line-height: 1.2; font-weight: 750; }
.long-caption { font-size: clamp(.5rem, 15cqi, .69rem); }
</style>
