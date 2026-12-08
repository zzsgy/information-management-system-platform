import type { ObjectDirective } from 'vue';

/** 帖子、评论和面板内的表情共用同一观察器，滚出屏幕后卸下动画，回来时从头播放。 */
let viewport: IntersectionObserver | undefined;
/** 至少露出少量图案再启动，避免页面边缘几个像素尚未滚入便提前播放。 */
const minimumVisible = .15;
export const vMotionVisible: ObjectDirective<HTMLElement> = {
  mounted(element) {
    if (typeof IntersectionObserver === 'undefined') {
      element.setAttribute('data-motion-visible', '');
      return;
    }
    viewport ??= new IntersectionObserver(entries => {
      for (const entry of entries) {
        entry.target.toggleAttribute('data-motion-visible', entry.intersectionRatio >= minimumVisible);
      }
    }, { threshold: minimumVisible });
    viewport.observe(element);
  },
  beforeUnmount(element) {
    viewport?.unobserve(element);
  },
};
