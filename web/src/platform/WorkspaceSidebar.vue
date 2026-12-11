<script setup lang="ts">
import Icon from "../preview/PlatformIcon.vue";
import { productionMonitorSummary } from "./portal";

defineProps<{
  applications: { code: string; name: string; icon: string }[];
  activeModule: string;
  activeRoute: string;
  groups: { name: string; items: { code: string; name: string }[] }[];
}>();
</script>

<template>
  <nav class="workspace-sidebar" :aria-label="activeModule === 'management' ? '系统设置' : '我的应用'">
    <template v-if="activeModule === 'management'">
      <div class="settings-title"><Icon name="settings" :size="19" />系统设置</div>
      <div class="workspace-subnav settings-nav">
        <section v-for="group in groups" :key="group.name">
          <h2>{{ group.name }}</h2>
          <a v-for="child in group.items" :key="child.code" :href="'#/' + child.code"
            :aria-current="child.code === activeRoute ? 'page' : undefined">{{ child.name }}</a>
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
          :href="'#/' + item.code"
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
.settings-title { display: flex; align-items: center; gap: 8px; padding: 8px; font-size: 17px; font-weight: 700; }
.workspace-subnav.settings-nav { margin: 8px 0; }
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
