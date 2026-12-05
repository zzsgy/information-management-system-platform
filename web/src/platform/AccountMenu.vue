<script setup lang="ts">
import { computed, nextTick, ref, useId } from "vue";
import Icon from "../preview/PlatformIcon.vue";

/** 顶栏和首页沿用同一份账号布局偏好。 */
type Layout = "cards" | "sidebar";
const props = defineProps<{
  /** 当前登录人的显示姓名，也供窄屏头像使用。 */
  name: string;
  /** 当前账号工号，在未绑定邮箱时辅助识别登录身份。 */
  employeeNo?: string;
  /** 当前账号绑定的公司邮箱，展示于下拉菜单头部。 */
  email?: string;
  /** 父组件已生效的工作台布局。 */
  layout: Layout;
}>();
/** 个人信息、外观弹窗、偏好保存及安全退出均交由父级统一处理。 */
const emit = defineEmits<{
  profile: [];
  appearance: [section: "themes" | "fonts"];
  quoteSettings: [];
  layout: [value: Layout];
  signOut: [];
}>();

/**
 * 提取头像单字标识：角色型称谓避免截取末尾泛化字（如“员”），员工姓名沿用末尾名字符。
 * @param rawName 当前账号的显示名称
 * @returns 用于圆形头像展示的单个字符
 */
function resolveAvatarGlyph(rawName: string): string {
  const trimmed = rawName.trim();
  if (!trimmed) return "用";
  if (/^[A-Za-z0-9]/.test(trimmed)) return trimmed[0]!.toUpperCase();
  if (/^(?:平台|系统|超级)?管理员$/.test(trimmed)) return "管";
  if (/(?:管理员|专员|人员|负责人|账号)$/.test(trimmed)) {
    return Array.from(trimmed)[0] ?? "管";
  }
  const chars = Array.from(trimmed);
  return chars[chars.length - 1] ?? "用";
}

/** 根据当前显示名称计算的头像字符。 */
const avatarGlyph = computed(() => resolveAvatarGlyph(props.name));
/** 当前生效布局的中文短标签，用于在主菜单行尾即时回显。 */
const currentLayoutLabel = computed(() => (props.layout === "cards" ? "顶部卡片" : "左侧导航"));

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
      <span class="avatar" aria-hidden="true">{{ avatarGlyph }}</span>
      <span class="profile-name">{{ name }}</span>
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
        <div class="account-menu-summary">
          <strong>{{ name }}</strong>
          <small v-if="email || employeeNo">{{ email || `工号 ${employeeNo}` }}</small>
        </div>
        <button type="button" aria-haspopup="dialog" autofocus @click="close(); emit('profile')">
          <Icon name="user" :size="16" />个人信息
        </button>
        <button type="button" aria-haspopup="dialog" @click="close(); emit('appearance', 'themes')">
          <Icon name="sun" :size="16" />主题设置
        </button>
        <button type="button" aria-haspopup="dialog" @click="close(); emit('appearance', 'fonts')">
          <span class="font-icon" aria-hidden="true">Aa</span>字体设置
        </button>
        <button ref="layoutEntry" type="button" @click="showLayouts(true)">
          <Icon name="grid" :size="16" />布局展示
          <span class="menu-hint">{{ currentLayoutLabel }}</span>
          <Icon class="trailing-icon" name="chevron" :size="13" />
        </button>
        <button type="button" aria-haspopup="dialog" @click="close(); emit('quoteSettings')">
          <Icon name="edit" :size="16" />首页词设置
        </button>
        <hr class="account-menu-divider" />
        <button type="button" class="account-logout-button" @click="close(); emit('signOut')">
          <Icon name="logout" :size="16" />退出登录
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
          <Icon :name="choice.icon" :size="16" />{{ choice.label }}
          <Icon v-if="layout === choice.value" class="trailing-icon" name="check" :size="15" />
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
  margin-inline-start: 2px;
  border-inline-end: 1.5px solid currentColor;
  border-block-end: 1.5px solid currentColor;
  transform: translateY(-2px) rotate(45deg);
  transition: transform 0.16s ease;
}

.account-menu:has(:popover-open) .profile-button,
.account-menu .profile-button:hover {
  background: var(--brand-soft);
  border-color: var(--brand);
  color: var(--brand-hover);
}

.account-menu:has(:popover-open) .profile-button::after {
  transform: translateY(2px) rotate(225deg);
}

.account-menu-panel {
  position: fixed;
  inset: 56px var(--page-gutter, 14px) auto auto;
  width: min(236px, calc(100vw - 28px));
  max-height: calc(100dvh - 72px);
  overflow-y: auto;
  margin: 0;
  padding: 6px;
  border: 1px solid var(--line);
  border-radius: 13px;
  background: var(--surface);
  color: var(--ink);
  box-shadow: 0 12px 32px color-mix(in srgb, var(--ink) 14%, transparent);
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

.account-menu-summary {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: 8px 10px 9px;
  margin-bottom: 4px;
  border-bottom: 1px solid var(--line);
}

.account-menu-summary strong {
  font-size: 13.5px;
  font-weight: 650;
  line-height: 1.3;
  color: var(--ink);
}

.account-menu-summary small {
  font-size: 12px;
  color: var(--text-secondary);
  overflow-wrap: anywhere;
}

.account-menu-panel button {
  display: flex;
  align-items: center;
  gap: 9px;
  width: 100%;
  min-height: 36px;
  padding: 7px 10px;
  border: 0;
  border-radius: var(--radius-control);
  background: transparent;
  color: inherit;
  text-align: start;
  font-size: 13px;
  font-weight: 500;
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

.menu-hint {
  margin-inline-start: auto;
  font-size: 12px;
  font-weight: 400;
  color: var(--text-secondary);
}

.account-menu-divider {
  margin: 5px 4px;
  border: 0;
  border-top: 1px solid var(--line);
}

.account-menu-panel .account-logout-button {
  color: var(--danger);
}

.account-menu-panel .account-logout-button:hover,
.account-menu-panel .account-logout-button:focus-visible {
  color: var(--danger);
  background: var(--danger-soft);
}

.font-icon {
  display: inline-grid;
  place-items: center;
  width: 16px;
  font-family: system-ui, sans-serif;
  font-size: 12.5px;
  font-weight: 700;
}

.trailing-icon {
  margin-inline-start: auto;
}

.menu-hint + .trailing-icon {
  margin-inline-start: 2px;
}

.layout-heading {
  display: flex;
  align-items: center;
  gap: 4px;
  margin-bottom: 4px;
  padding-bottom: 4px;
  border-bottom: 1px solid var(--line);
  font-size: 13px;
}

.layout-heading button {
  width: 32px;
  min-height: 32px;
  justify-content: center;
  padding: 0;
}

.layout-heading svg {
  transform: rotate(180deg);
}
</style>
