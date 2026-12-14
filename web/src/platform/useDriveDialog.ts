import { onBeforeUnmount, onMounted, ref } from "vue";

/** 文件详情和授权面板可以叠开，关闭时将键盘焦点还给各自的入口。 */
export function useDriveDialog() {
  const closeButton = ref<HTMLButtonElement>();
  let trigger: Element | null;
  onMounted(() => {
    trigger = document.activeElement;
    closeButton.value?.focus({ preventScroll: true });
  });
  onBeforeUnmount(() => {
    if (trigger instanceof HTMLElement && trigger.isConnected) trigger.focus({ preventScroll: true });
  });

  // 操作随权限、表单和版本变化，Tab 的首尾必须以当前可见控件为准。
  function keepFocus(event: KeyboardEvent) {
    const panel = event.currentTarget as HTMLElement;
    const actions = [...panel.querySelectorAll<HTMLElement>(
      "a[href],button,input,textarea,select,[tabindex]",
    )].filter(item => item.tabIndex >= 0 && !item.matches(":disabled") && item.getClientRects().length);
    const first = actions[0], last = actions.at(-1);
    if (event.target === (event.shiftKey ? first : last)) {
      event.preventDefault();
      (event.shiftKey ? last : first)?.focus();
    }
  }
  return { closeButton, keepFocus };
}
