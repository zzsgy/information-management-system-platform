<script setup lang="ts">
import { computed, ref, watch } from "vue";
import Icon from "../preview/PlatformIcon.vue";
import { productionMonitorSummary } from "./portal";

const props = defineProps<{
  applications: { code: string; name: string; icon: string; entry?: string }[];
  /** 业务区不设置独立标题。 */
  sectionName: string;
  activeModule: string;
  activeRoute: string;
  groups: { name: string; items: { code: string; name: string }[] }[];
}>();

/** 检索只在当前账号获准的菜单里进行，别名不能创建入口或改变授权范围。 */
const settingTerms: Record<string, string> = {
  people: "姓名 工号 密码 重置密码 新增人员",
  "people?tab=departments": "部门树",
  "roles?view=assign": "分配人员角色 公盘 档案 业务管理员",
  roles: "角色与权限 批量",
  "roles?view=effective": "个人权限 来源 拒绝",
  settings: "总经理 负责人 分管领导",
  personnel: "转岗 离职 交接",
  "portal-admin?tab=sites": "常用网站 快捷入口",
  "imports?type=EMPLOYEE": "批量 Excel",
  "imports?type=DEPARTMENT": "批量 Excel",
  "scanning?tab=devices": "扫描仪",
  "operations-console": "维护 检查 授权有效期 日历",
  "operations-console?view=services": "Office",
  "operations-console?view=backup": "备份 还原",
  "message-service": "邮箱 邮件",
  operations: "消息 发送 投递",
  audit: "操作记录 请求编号 日志",
};
const filter = ref("");
const filterInput = ref<HTMLInputElement>();
const settingsNav = ref<HTMLElement>();
const searchable = computed(() => props.groups.flatMap(group => group.items).length > 5);
const matches = computed(() => {
  const term = filter.value.trim().toLowerCase();
  if (!term) return props.groups;
  return props.groups.map(group => ({
    name: group.name,
    items: group.items.filter(item =>
      `${group.name} ${item.name} ${settingTerms[item.code] ?? ""}`.toLowerCase().includes(term)),
  })).filter(group => group.items.length);
});
function clearFilter() {
  filter.value = "";
  filterInput.value?.focus();
}
/** 中文输入法确认候选词时不跳页。多个匹配项先聚焦第一项，再用 Tab 挑选。 */
function selectMatch(event: KeyboardEvent) {
  if (event.isComposing) return;
  const links = settingsNav.value!.querySelectorAll("a");
  if (event.key === "Enter" && links.length === 1) links[0]!.click();
  else links[0]?.focus();
}
watch(() => props.activeRoute, () => { filter.value = ""; });
watch([() => props.activeRoute, filter], () => {
  if (!filter.value) settingsNav.value?.querySelector('[aria-current="page"]')?.scrollIntoView({ block: "nearest" });
}, { flush: "post" });
</script>

<template>
  <nav class="workspace-sidebar" :aria-label="sectionName || '我的应用'">
    <template v-if="sectionName">
      <div class="settings-header">
        <div class="settings-title"><Icon :name="activeModule === 'maintenance' ? 'shield' : 'settings'" :size="18" />{{ sectionName }}</div>
        <div v-if="searchable" class="settings-find">
          <Icon name="search" :size="15" />
          <input ref="filterInput" v-model="filter" type="search" aria-label="查找设置"
            placeholder="查找设置" autocomplete="off" maxlength="60"
            @keydown.enter="selectMatch" @keydown.down.prevent="selectMatch"
            @keydown.esc="filter && ($event.preventDefault(), clearFilter())" />
          <button v-if="filter" type="button" aria-label="清空设置搜索" @click="clearFilter">
            <Icon name="close" :size="14" />
          </button>
        </div>
      </div>
      <div ref="settingsNav" class="workspace-subnav settings-nav">
        <p v-if="!matches.length" class="settings-empty" role="status">
          没有匹配的设置
          <button type="button" class="text-button" @click="clearFilter">显示全部设置</button>
        </p>
        <section v-for="group in matches" :key="group.name">
          <h2>{{ group.name }}</h2>
          <a v-for="child in group.items" :key="child.code" :href="'#/' + child.code"
            :aria-current="child.code === activeRoute ? 'page' : undefined"
            @click="filter = ''">{{ child.name }}</a>
        </section>
      </div>
    </template>
    <template v-else>
      <a
        href="#/home"
        class="workspace-module-link"
        :class="{ active: activeModule === 'home' }"
        :aria-current="activeModule === 'home' ? 'page' : undefined"
      >
        <Icon name="home" :size="20" />
        <span>首页</span>
      </a>
      <template v-for="item in applications" :key="item.code">
        <a
          :title="item.code === 'production' ? productionMonitorSummary : undefined"
          :href="'#/' + (item.entry ?? item.code)"
          class="workspace-module-link"
          :class="{ active: activeModule === item.code }"
          :aria-current="
            activeModule === item.code && !groups.length ? 'page' : undefined
          "
        >
          <span class="application-icon"
            ><Icon :name="item.icon" :size="22"
          /></span>
          <span>{{ item.name }}</span>
          <span class="application-trailing">
            <Icon
              :name="
                activeModule === item.code && groups.length ? 'down' : 'chevron'
              "
              :size="15"
            />
          </span>
        </a>
        <div
          v-if="activeModule === item.code && groups.length"
          class="workspace-subnav"
          :aria-label="item.name + '子模块'"
        >
          <section v-for="group in groups" :key="group.name">
            <h2 v-if="group.name">{{ group.name }}</h2>
            <a
              v-for="child in group.items"
              :key="child.code"
              :href="'#/' + child.code"
              :aria-current="child.code === activeRoute ? 'page' : undefined"
            >
              {{ child.name }}
              <Icon v-if="group.name" name="chevron" :size="14" />
            </a>
          </section>
        </div>
      </template>
    </template>
  </nav>
</template>

<style scoped>
.settings-title { display: flex; align-items: center; gap: 8px; padding: 5px 8px; font-size: 16px; font-weight: 700; }
.settings-find { display: flex; align-items: center; position: relative; margin: 9px 0 2px; }
.settings-find > svg { position: absolute; left: 10px; color: var(--text-secondary); pointer-events: none; }
.settings-find input {
  width: 100%;
  min-width: 0;
  height: 36px;
  padding: 6px 29px 6px 31px;
  font-size: 13px;
  border: 1px solid var(--line);
  background: var(--surface-muted);
  color: var(--ink);
}
.settings-find input::-webkit-search-cancel-button { display: none; }
.settings-find button {
  position: absolute;
  right: 3px;
  display: grid;
  place-items: center;
  width: 28px;
  height: 28px;
  border: 0;
  background: none;
  color: var(--text-secondary);
}
.settings-empty { padding: 8px; margin: 0; font-size: 13px; color: var(--text-secondary); }
.settings-empty button { display: block; margin-top: 6px; padding-left: 0; }
.workspace-subnav.settings-nav { margin: 5px 0 0; gap: 14px; align-content: start; }
@media (min-width: 761px) {
  .workspace-sidebar > .workspace-subnav.settings-nav {
    min-height: 0;
    flex: 1;
    overflow-y: auto;
    margin-inline: -4px;
    padding: 4px;
    scrollbar-width: thin;
    scrollbar-color: var(--line) transparent;
  }
}
.workspace-sidebar {
  display: flex;
  flex-direction: column;
  align-items: stretch;
  gap: 5px;
  padding: 16px 12px;
  border-radius: 14px;
  border-inline-end: 1px solid var(--line);
  background: color-mix(in srgb, var(--surface) 92%, var(--brand-soft));
  box-shadow: var(--shadow);
  color: var(--ink);
}

/* 图片主题让壁纸透过侧栏，表面色仍随深浅主题变化。 */
:root[data-wallpaper="true"] .workspace-sidebar {
  background: color-mix(in srgb, var(--surface) 72%, transparent);
  backdrop-filter: blur(14px);
}

.workspace-module-link {
  display: grid;
  grid-template-columns: 22px minmax(0, 1fr) 14px;
  align-items: center;
  gap: 9px;
  min-height: 45px;
  padding: 7px 9px;
  border-radius: 8px;
  color: var(--ink);
  font-size: 14px;
  font-weight: 600;
  text-decoration: none;
}

.workspace-module-link:hover,
.workspace-module-link:focus-visible {
  background: var(--surface-muted);
  color: var(--brand-hover);
}

.workspace-module-link:focus-visible {
  outline: 2px solid var(--brand);
  outline-offset: 2px;
}

.workspace-module-link.active {
  color: var(--brand-hover);
  background: var(--brand-soft);
  font-weight: 650;
}

.workspace-sidebar .application-icon,
.workspace-sidebar .application-trailing {
  display: flex;
  align-items: center;
  justify-content: center;
  width: auto;
  height: auto;
  background: transparent;
  color: inherit;
}

.workspace-sidebar .application-trailing {
  opacity: 0.65;
}

.workspace-subnav a:hover,
.workspace-subnav a:focus-visible,
.workspace-subnav a[aria-current="page"] {
  background: var(--brand-soft);
  color: var(--brand-hover);
}

.workspace-subnav a:focus-visible {
  outline: 2px solid var(--brand);
  outline-offset: 2px;
}

/* 分组标题用短线分层，可进入的页面用箭头标识。 */
.workspace-subnav {
  display: grid;
  gap: 12px;
  margin: 4px 0 6px 9px;
  padding: 0;
  border: 0;
}

.workspace-subnav h2 {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 0 8px 4px;
  color: var(--text-secondary);
  font-size: 13px;
  line-height: 1.5;
  font-weight: 700;
}

.workspace-subnav h2::after {
  content: "";
  flex: 1;
  border-top: 1px solid var(--line);
}

.workspace-subnav a {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
  min-height: 36px;
  padding: 6px 8px 6px 14px;
  border-radius: 6px;
  font-size: 14px;
  line-height: 1.45;
  font-weight: 500;
  text-decoration: none;
}

.workspace-subnav a .p-icon {
  flex: none;
  color: var(--text-secondary);
}

.workspace-subnav a[aria-current="page"] {
  font-weight: 650;
}

</style>
