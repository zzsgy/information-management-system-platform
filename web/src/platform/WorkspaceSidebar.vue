<script setup lang="ts">
import Icon from "../preview/PlatformIcon.vue";
import biolinkLogo from "./assets/biolink-logo.png";
import { productionMonitorSummary } from "./portal";

defineProps<{
  applications: { code: string; name: string; icon: string }[];
  activeModule: string;
  activeRoute: string;
  groups: { name: string; items: { code: string; name: string }[] }[];
}>();
</script>

<template>
  <nav class="workspace-sidebar" aria-label="我的应用">
    <div class="workspace-sidebar-brand">
      <span class="workspace-sidebar-logo"
        ><img :src="biolinkLogo" alt="BIO-LINK"
      /></span>
    </div>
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
      <!-- 首页预留模块仅说明开发状态，真实应用继续使用原有导航链接。 -->
      <div v-if="item.code === 'production-monitor'" class="workspace-upcoming">
        <Icon :name="item.icon" :size="19" />
        <span>{{ item.name }}</span>
        <small>规划中</small>
        <p>{{ productionMonitorSummary }}</p>
      </div>
      <a
        v-else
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
        :class="{ 'management-subnav': item.code === 'management' }"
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
  </nav>
</template>

<style scoped>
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

.workspace-sidebar-brand {
  padding: 0 4px 14px;
  margin-bottom: 4px;
  border-bottom: 1px solid var(--line);
}

.workspace-sidebar-logo {
  display: block;
  width: 86%;
  margin-inline: auto;
  padding: 9px 12px;
}

.workspace-sidebar-logo img {
  display: block;
  width: 100%;
  height: auto;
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

.workspace-upcoming {
  display: grid;
  grid-template-columns: 22px minmax(0, 1fr) auto;
  align-items: center;
  gap: 6px;
  min-height: 40px;
  padding: 6px 8px;
  color: var(--text-secondary);
  font-size: 13px;
  line-height: 1.45;
}

.workspace-upcoming small {
  padding: 1px 4px;
  border: 1px solid var(--line);
  border-radius: 4px;
  font-size: 10px;
  white-space: nowrap;
}

.workspace-upcoming p {
  grid-column: 2 / -1;
  margin: 0;
  font-size: 12px;
}

/* 较窄的菜单把状态移到名称下方，避免长模块名单字换行。 */
@media (max-width: 1380px) {
  .workspace-upcoming {
    grid-template-columns: 22px minmax(0, 1fr);
    row-gap: 2px;
  }
  .workspace-upcoming svg { grid-row: span 2; }
  .workspace-upcoming small { grid-column: 2; justify-self: start; }
}

.workspace-subnav {
  margin-inline: 19px 2px;
  padding-left: 10px;
  border-left: 1px solid var(--line);
}

.workspace-subnav a {
  display: block;
  padding: 6px;
  border-radius: 5px;
  color: var(--ink);
  font-size: 12px;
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
.management-subnav {
  display: grid;
  gap: 12px;
  margin: 4px 0 6px 9px;
  padding: 0;
  border: 0;
}

.management-subnav h2 {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 0 8px 4px;
  color: var(--text-secondary);
  font-size: 13px;
  line-height: 1.5;
  font-weight: 700;
}

.management-subnav h2::after {
  content: "";
  flex: 1;
  border-top: 1px solid var(--line);
}

.management-subnav a {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
  min-height: 36px;
  padding: 6px 8px 6px 14px;
  border-radius: 6px;
  font-size: 15px;
  line-height: 1.45;
  font-weight: 500;
  text-decoration: none;
}

.management-subnav a .p-icon {
  flex: none;
  color: var(--text-secondary);
}

.management-subnav a[aria-current="page"] {
  box-shadow: inset 3px 0 var(--brand);
  font-weight: 650;
}

@media (max-width: 760px) {
  .workspace-sidebar {
    margin: 12px var(--page-gutter) 0;
    display: grid;
    grid-template-columns: repeat(auto-fit, minmax(min(100%, 140px), 1fr));
    padding: 10px;
  }

  .workspace-sidebar-brand {
    display: none;
  }

  .workspace-subnav {
    grid-column: 1 / -1;
    display: flex;
    flex-wrap: wrap;
    gap: 8px;
  }

  .management-subnav {
    display: grid;
    grid-template-columns: repeat(auto-fit, minmax(min(100%, 160px), 1fr));
    align-items: start;
    gap: 12px;
    margin-inline: 0;
  }
}
</style>
