<script setup lang="ts">
import { nextTick, ref, useId } from "vue";
import Icon from "../preview/PlatformIcon.vue";

/** 顶栏和首页沿用同一份账号布局偏好。 */
type Layout = "cards" | "sidebar";
defineProps<{
  /** 当前登录人的显示姓名，也供窄屏头像使用。 */
  name: string;
  /** 父组件已生效的工作台布局。 */
  layout: Layout;
}>();
/** 个人信息、外观弹窗与偏好保存均交由原有入口处理。 */
const emit = defineEmits<{
  profile: [];
  appearance: [section: "themes" | "fonts"];
  quoteSettings: [];
  layout: [value: Layout];
}>();

/** 原生弹层通过唯一标识与姓名按钮关联，支持 Esc 和点击外部收起。 */
const panelId = useId();
const panel = ref<HTMLElement>();
const trigger = ref<HTMLButtonElement>();
/** 子视图返回时把焦点交回主菜单的布局入口。 */
const layoutEntry = ref<HTMLButtonElement>();
const showingLayouts = ref(false);
/** 布局值与原工作台的导航模式一致。 */
const choices = [
  { value: "cards", label: "顶部卡片", icon: "grid" },
  { value: "sidebar", label: "左侧导航", icon: "menu" },
] as const;

/** 在同一弹层内切换布局子视图，焦点跟随当前选择或返回入口。 */
async function showLayouts(show: boolean) {
  showingLayouts.value = show;
  await nextTick();
  if (show) panel.value?.querySelector<HTMLButtonElement>('[aria-pressed="true"]')?.focus();
  else layoutEntry.value?.focus();
}

/** 先恢复触发按钮焦点，使原生对话框关闭时能够返回姓名按钮。 */
function close() {
  panel.value?.hidePopover();
  trigger.value?.focus();
}

/** Tab 移至弹层及触发按钮以外时收起，保持自然的页面焦点顺序。 */
function onFocusOut(event: FocusEvent) {
  const container = event.currentTarget as HTMLElement;
  if (event.relatedTarget instanceof Node && !container.contains(event.relatedTarget)) {
    panel.value?.hidePopover();
  }
}
</script>

<template>
  <div class="account-menu" @focusout="onFocusOut">
    <button
      ref="trigger"
      type="button"
      class="profile-button"
      :aria-label="name + '，账号菜单'"
      :popovertarget="panelId"
    >
      <span class="avatar" aria-hidden="true">{{ name.slice(-1) }}</span>
      <span>{{ name }}</span>
    </button>
    <div
      :id="panelId"
      ref="panel"
      class="account-menu-panel"
      popover="auto"
      role="group"
      :aria-label="showingLayouts ? '布局展示' : '账号菜单'"
      @beforetoggle="$event.newState === 'closed' && (showingLayouts = false)"
    >
      <template v-if="!showingLayouts">
        <button type="button" aria-haspopup="dialog" autofocus @click="close(); emit('profile')">
          <Icon name="user" :size="17" />个人信息
        </button>
        <button type="button" aria-haspopup="dialog" @click="close(); emit('appearance', 'themes')">
          <Icon name="sun" :size="17" />主题设置
        </button>
        <button type="button" aria-haspopup="dialog" @click="close(); emit('appearance', 'fonts')">
          <span class="font-icon" aria-hidden="true">Aa</span>字体设置
        </button>
        <button ref="layoutEntry" type="button" @click="showLayouts(true)">
          <Icon name="grid" :size="17" />布局展示
          <Icon class="trailing-icon" name="chevron" :size="14" />
        </button>
        <button type="button" aria-haspopup="dialog" @click="close(); emit('quoteSettings')">
          <Icon name="edit" :size="17" />首页词设置
        </button>
      </template>
      <template v-else>
        <div class="layout-heading">
          <button type="button" aria-label="返回账号菜单" title="返回账号菜单" @click="showLayouts(false)">
            <Icon name="chevron" :size="15" />
          </button>
          <strong>布局展示</strong>
        </div>
        <button
          v-for="choice in choices"
          :key="choice.value"
          type="button"
          :aria-pressed="layout === choice.value"
          @click="close(); emit('layout', choice.value)"
        >
          <Icon :name="choice.icon" :size="17" />{{ choice.label }}
          <Icon v-if="layout === choice.value" class="trailing-icon" name="check" :size="16" />
        </button>
      </template>
    </div>
  </div>
</template>

<style scoped>
.profile-button::after {
  content: "";
  width: 6px;
  height: 6px;
  border-inline-end: 1.5px solid currentColor;
  border-block-end: 1.5px solid currentColor;
  transform: translateY(-2px) rotate(45deg);
}

.account-menu:has(:popover-open) .profile-button,
.account-menu .profile-button:hover {
  background: var(--brand-soft);
  border-radius: var(--radius-control);
  color: var(--brand-hover);
}

.account-menu:has(:popover-open) .profile-button::after {
  transform: translateY(2px) rotate(225deg);
}

.account-menu-panel {
  position: fixed;
  inset: 56px var(--page-gutter, 14px) auto auto;
  width: min(204px, calc(100vw - 28px));
  max-height: calc(100dvh - 72px);
  overflow-y: auto;
  margin: 0;
  padding: 6px;
  border: 1px solid var(--line);
  border-radius: 12px;
  background: var(--surface);
  color: var(--ink);
  box-shadow: 0 8px 28px color-mix(in srgb, var(--ink) 16%, transparent);
}

/* 与库位选择器一样使用浏览器的按钮锚点，窄屏可自动翻转。 */
@supports (position-area: block-end) {
  .account-menu-panel {
    inset: auto;
    margin-block: 6px;
    position-area: block-end span-inline-start;
    justify-self: end;
    position-try-fallbacks: flip-inline, flip-block, flip-block flip-inline;
  }
}

.account-menu-panel button {
  display: flex;
  align-items: center;
  gap: 10px;
  width: 100%;
  min-height: 40px;
  padding: 8px 10px;
  border: 0;
  border-radius: var(--radius-control);
  background: transparent;
  color: inherit;
  text-align: start;
  font-size: 14px;
}

.account-menu-panel button:hover,
.account-menu-panel button:focus-visible,
.account-menu-panel button[aria-pressed="true"] {
  color: var(--brand-hover);
  background: var(--brand-soft);
}

.account-menu-panel button:focus-visible {
  outline: 2px solid var(--brand);
  outline-offset: -2px;
}

.font-icon {
  width: 17px;
  font-family: system-ui, sans-serif;
  font-size: 13px;
  font-weight: 600;
}

.trailing-icon {
  margin-inline-start: auto;
}

.layout-heading {
  display: flex;
  align-items: center;
  gap: 4px;
  margin-bottom: 4px;
  padding-bottom: 4px;
  border-bottom: 1px solid var(--line);
  font-size: 14px;
}

.layout-heading button {
  width: 34px;
  min-height: 34px;
  justify-content: center;
  padding: 0;
}

.layout-heading svg {
  transform: rotate(180deg);
}
</style>
