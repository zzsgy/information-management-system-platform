<script setup lang="ts">
import EmptyState from "./EmptyState.vue";
import { computed, defineAsyncComponent, onActivated, onDeactivated, ref } from "vue";
import Icon from "../preview/PlatformIcon.vue";
import { api, profile } from "./api";
import {
  type Announcement,
  type Site,
  portalTime,
  siteCategories,
} from "./portal";
import PortalTasks from "./PortalTasks.vue";
import WorkspaceRoomSchedule from "./WorkspaceRoomSchedule.vue";
import biolinkLogo from "./assets/biolink-logo.png";
import dingtalkIcon from "./assets/dingtalk-site-icon.png";
import { siteIconForHost } from "./siteIcons";
const AnnouncementReader = defineAsyncComponent(() => import("./AnnouncementReader.vue"));
const props = defineProps<{
  applications: { code: string; name: string; icon: string }[];
  layout: "cards" | "sidebar";
}>();
const emit = defineEmits<{ layout: [value: "cards" | "sidebar"] }>();

const announcements = ref<Announcement[]>([]),
  sites = ref<Site[]>([]),
  loaded = ref(false),
  error = ref("");
let refreshing = false;
const readerId = ref("");
const orderedAnnouncements = computed(() =>
  [...announcements.value].sort((a, b) => Number(!!a.viewed) - Number(!!b.viewed)),
);
function markRead(id: string) {
  const row = announcements.value.find((item) => item.id === id);
  if (row) row.viewed = true;
}
onDeactivated(() => { readerId.value = ""; });
/** 按域名匹配本机品牌标识；其他站点的首字图标按域名取色，调整排序时仍可辨认。 */
const iconAccents = ["var(--brand)", "var(--success)", "var(--warning)", "var(--danger)"];
const siteEntries = computed(() => sites.value.map(site => {
  let host = "";
  try {
    host = new URL(site.url).hostname.replace(/^www\./, "");
  } catch {
    // 浏览器无法解析的历史地址仍显示首字图标，其他站点继续正常渲染。
  }
  let colorIndex = 0;
  for (const char of host) colorIndex += char.charCodeAt(0);
  const brandIcon = host === "biolink.city" ? biolinkLogo : host === "dingtalk.com" ? dingtalkIcon : undefined;
  return {
    ...site,
    icon: site.category === "QUICK_LINK" ? brandIcon : brandIcon ?? siteIconForHost(host),
    showBrandMark: host === "biolink.city",
    initial: Array.from(site.name.trim())[0],
    accent: iconAccents[colorIndex % iconAccents.length],
  };
}));
const siteShortcuts = computed(() => siteEntries.value.filter(site => site.category === "QUICK_LINK"));
/** 分组按固定顺序显示。首次优先展示有内容的分组，员工可随时查看空组。 */
const officeCategories = ["COMMON_SITE", "ONLINE_TOOL", "SOFTWARE_DOWNLOAD"] as const;
const chosenCategory = ref<(typeof officeCategories)[number]>();
const officeSiteGroups = computed(() =>
  officeCategories.map((category) => ({
    category,
    name: siteCategories[category],
    sites: siteEntries.value.filter((site) => site.category === category),
  })),
);
const activeCategory = computed(() =>
  chosenCategory.value ?? officeSiteGroups.value.find(group => group.sites.length)?.category ?? officeCategories[0],
);
/** 键盘切换时把焦点移到新页签，左右方向键在首尾间循环。 */
function focusOfficeTab(index: number) {
  const category = officeCategories[(index + officeCategories.length) % officeCategories.length];
  chosenCategory.value = category;
  document.getElementById("workspace-tab-" + category)?.focus();
}
/** 工作台会被缓存，重新进入时按北京时间更新日期和问候。 */
const today = ref(new Date());
const calendarFormat = new Intl.DateTimeFormat("zh-CN", {
  timeZone: "Asia/Shanghai",
  year: "numeric",
  month: "2-digit",
  day: "2-digit",
  weekday: "long",
  hour: "numeric",
  hourCycle: "h23",
});
const calendar = computed(() => Object.fromEntries(
  calendarFormat.formatToParts(today.value).map(({ type, value }) => [type, value]),
));
const greeting = computed(() => {
  const hour = Number(calendar.value.hour);
  return hour < 12 ? "上午好" : hour < 18 ? "下午好" : "晚上好";
});
const descriptions: Record<string, string> = {
  drive: "共享资料，有序协作。",
  archive: "档案查询、审批与借还。",
  meetings: "预约会议室，处理参会邀请。",
  "data-intake": "数据源、映射与同步任务。",
  management: "组织、权限与运行维护。",
};
/** 返回时直接显示本会话已加载的内容，并在后台获取最新数据。 */
async function loadHome(activity = true) {
  today.value = new Date();
  if (refreshing) return;
  refreshing = true;
  error.value = "";
  try {
    const data = await api<{
      announcements: Announcement[];
      sites: Site[];
    }>("/portal/home", {}, activity);
    announcements.value = data.announcements;
    sites.value = data.sites;
    loaded.value = true;
  } catch (e) {
    error.value = (e as Error).message;
  } finally {
    refreshing = false;
  }
}
function confirmed() { void loadHome(false); }
onActivated(() => {
  void loadHome();
  window.addEventListener("announcement-confirmed", confirmed);
});
onDeactivated(() => window.removeEventListener("announcement-confirmed", confirmed));
</script>
<template>
  <div
    class="platform-page-content workspace"
    :class="layout === 'cards' ? 'workspace-with-cards' : 'workspace-with-sidebar'"
  >
    <div class="workspace-intro">
      <section class="welcome" aria-labelledby="workspace-greeting">
        <div class="workspace-headline">
          <time class="calendar-leaf" :datetime="`${calendar.year}-${calendar.month}-${calendar.day}`">
            <span>{{ calendar.month }}月</span>
            <strong>{{ calendar.day }}</strong>
          </time>
          <div class="greeting-copy">
            <div class="greeting-meta"><span>工作台</span><span>{{ calendar.year }}年 · {{ calendar.weekday }}</span></div>
            <h1 id="workspace-greeting">{{ greeting }}，{{ profile?.user.name }}。</h1>
          </div>
        </div>
        <div class="workspace-controls">
          <div
            class="workspace-layout-picker"
            role="group"
            aria-label="工作台布局"
          >
            <button
              type="button"
              :aria-pressed="layout === 'cards'"
              @click="emit('layout', 'cards')"
            >
              <Icon name="grid" :size="16" />顶部卡片
            </button>
            <button
              type="button"
              :aria-pressed="layout === 'sidebar'"
              @click="emit('layout', 'sidebar')"
            >
              <Icon name="menu" :size="16" />左侧导航
            </button>
          </div>
        </div>
      </section>
      <p v-if="error" class="form-error" role="alert">{{ error }}</p>
    </div>

    <nav
      v-if="props.layout === 'cards' && applications.length"
      class="application-grid portal-applications"
      aria-label="我的应用"
    >
      <a
        v-for="item in applications"
        :key="item.code"
        class="application-card"
        :data-module="item.code"
        :href="'#/' + item.code"
      >
        <div class="application-copy">
          <h2>{{ item.name }}</h2>
          <p v-if="descriptions[item.code]">{{ descriptions[item.code] }}</p>
        </div>
        <span class="application-icon" aria-hidden="true"
          ><Icon :name="item.icon" :size="22"
        /></span>
        <span class="application-trailing" aria-hidden="true"
          ><Icon name="arrow" :size="15"
        /></span>
      </a>
    </nav>
    <div class="portal-home-grid">
      <div class="workspace-tasks"><PortalTasks compact /></div>
      <section class="panel portal-panel workspace-news">
        <div class="portal-heading">
          <h2>通知公告</h2>
          <a class="text-button" href="#/announcements">查看公告与历史 ↗</a>
        </div>
        <div class="workspace-panel-body">
          <a
            v-for="item in orderedAnnouncements"
            :key="item.id"
            class="portal-home-notice"
            :href="`#/announcements?id=${item.id}`"
            @click.exact.prevent="readerId = item.id"
            ><strong
              ><span v-if="item.pinned" class="portal-pin">置顶</span
              >{{ item.title }}
              <span class="announcement-read-state" :class="{ unread: !item.viewed }">
                {{ item.viewed ? "已读" : "未读" }}
              </span></strong
            ><span class="portal-meta"
              ><span class="announcement-owner" :class="{ mine: item.isCreator }">{{ item.isCreator ? "我创建的" : "他人创建的" }}</span>
              <span>{{ item.category }}</span
              ><span>{{ item.publisherName }}</span
              ><span>{{ item.publisherDepartment }}</span
              ><time>{{ portalTime(item.publishedAt) }}</time></span
            ></a
          >
          <EmptyState
            v-if="loaded && !announcements.length"
            icon="bell"
            title="暂无公告"
            hint="这里显示最近发布的 5 条公告，包括已到期公告"
          />
        </div>
      </section>
      <WorkspaceRoomSchedule />
      <section class="panel portal-panel shortcut-panel" aria-labelledby="shortcut-title">
        <div class="portal-heading">
          <h2 id="shortcut-title">快捷入口</h2>
        </div>
        <div class="workspace-panel-body">
          <ul v-if="siteShortcuts.length" class="portal-site-grid">
            <li v-for="site in siteShortcuts" :key="site.id">
              <a
                class="portal-site"
                :href="site.url"
                target="_blank"
                rel="noopener noreferrer"
              >
                <span class="portal-site-icon" aria-hidden="true">
                  <span
                    v-if="site.icon"
                    :class="{ 'portal-site-brand-mark': site.showBrandMark }"
                  >
                    <img :src="site.icon" alt="" />
                  </span>
                  <span v-else>{{ site.initial }}</span>
                </span>
                <strong>{{ site.name }}</strong>
              </a>
            </li>
          </ul>
          <EmptyState v-else-if="loaded" icon="external" title="暂无快捷入口" />
          <section
            v-if="loaded"
            class="office-sites"
            aria-label="网站分组"
          >
            <div class="office-site-tabs" role="tablist" aria-label="网站分组">
              <button
                v-for="(group, index) in officeSiteGroups"
                :key="group.category"
                :id="'workspace-tab-' + group.category"
                role="tab"
                type="button"
                :aria-selected="activeCategory === group.category"
                :aria-controls="'workspace-sites-' + group.category"
                :tabindex="activeCategory === group.category ? 0 : -1"
                @click="chosenCategory = group.category"
                @keydown.left.prevent="focusOfficeTab(index - 1)"
                @keydown.right.prevent="focusOfficeTab(index + 1)"
                @keydown.home.prevent="focusOfficeTab(0)"
                @keydown.end.prevent="focusOfficeTab(officeCategories.length - 1)"
              >
                {{ group.name }}
              </button>
            </div>
            <div class="office-site-panels">
              <div
                v-for="group in officeSiteGroups"
                :key="group.category"
                v-show="activeCategory === group.category"
                class="office-site-panel"
                role="tabpanel"
                :id="'workspace-sites-' + group.category"
                :aria-labelledby="'workspace-tab-' + group.category"
                :tabindex="group.sites.length ? undefined : 0"
              >
                <ul v-if="group.sites.length" class="office-site-links">
                  <li v-for="site in group.sites" :key="site.id">
                    <a :href="site.url" :title="site.name" target="_blank" rel="noopener noreferrer">
                      <span
                        class="office-site-icon"
                        aria-hidden="true"
                        :style="{ '--site-accent': site.accent }"
                      >
                        <span v-if="site.icon" :class="{ 'office-brand-mark': site.showBrandMark }">
                          <img :src="site.icon" alt="" loading="lazy" />
                        </span>
                        <span v-else>{{ site.initial }}</span>
                      </span>
                      <span class="office-site-name">{{ site.name }}</span>
                    </a>
                  </li>
                </ul>
                <p v-else class="site-group-empty">暂无{{ group.name }}</p>
              </div>
            </div>
          </section>
        </div>
      </section>
    </div>
    <AnnouncementReader v-if="readerId" :id="readerId" @read="markRead" @close="readerId = ''" />
  </div>
</template>

<style scoped>
.workspace {
  container: workspace / inline-size;
}

.workspace .welcome {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 18px;
  padding: clamp(17px, 2.3vw, 32px);
  margin: 0 0 16px;
  border: 1px solid var(--line);
  border-radius: 16px;
  background: linear-gradient(105deg, var(--brand-soft), var(--surface) 78%);
}
.workspace-headline {
  display: flex;
  align-items: center;
  gap: clamp(14px, 1.6vw, 24px);
  min-width: 0;
}
.calendar-leaf {
  display: grid;
  flex: none;
  min-width: 4.6rem;
  overflow: hidden;
  border: 1px solid color-mix(in srgb, var(--brand) 24%, var(--line));
  border-radius: 10px;
  background: var(--surface);
  text-align: center;
  font-variant-numeric: tabular-nums;
}
.calendar-leaf span {
  padding: 2px 6px;
  color: var(--brand-contrast);
  background: var(--brand);
  font-size: .8rem;
  font-weight: 600;
}
.calendar-leaf strong {
  padding: 2px 6px 5px;
  color: var(--ink);
  font-size: 2.05rem;
  line-height: 1.2;
}
.greeting-meta {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 4px 12px;
  margin-bottom: 4px;
  color: var(--text-secondary);
  font-size: .9rem;
}
.greeting-meta span:first-child {
  color: var(--brand);
  font-weight: 650;
}
.workspace .welcome h1 {
  margin: 0;
  color: var(--ink);
  font-size: clamp(1.6rem, 2.2vw, 2.3rem);
  line-height: 1.35;
  overflow-wrap: anywhere;
}
.workspace-layout-picker {
  display: inline-flex;
  gap: 3px;
  padding: 3px;
  border: 1px solid var(--line);
  border-radius: 10px;
  background: var(--surface-muted);
}
.workspace-layout-picker button {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-height: 34px;
  padding: 6px 10px;
  border: 0;
  border-radius: 6px;
  background: transparent;
  color: var(--text-secondary);
  font: inherit;
  font-size: .86rem;
  white-space: nowrap;
  cursor: pointer;
}

.workspace-layout-picker button:hover {
  background: var(--brand-soft);
  color: var(--brand);
}
.workspace-layout-picker button[aria-pressed="true"] {
  background: var(--surface);
  color: var(--brand-hover);
  box-shadow: 0 1px 4px color-mix(in srgb, var(--ink) 18%, transparent);
  font-weight: 600;
}

.workspace .portal-applications {
  grid-template-columns: repeat(auto-fit, minmax(min(100%, 13rem), 1fr));
  gap: clamp(12px, 1.25vw, 22px);
  margin: 0 0 clamp(14px, 2.4dvh, 22px);
}
.portal-applications .application-card {
  --app-accent: color-mix(in srgb, #357df5 75%, var(--brand));
  grid-template-columns: minmax(0, 1fr) auto;
  gap: clamp(8px, 1vw, 16px);
  min-height: clamp(68px, 9.75dvh, 98px);
  padding: clamp(10px, 1.5dvh, 18px) clamp(14px, 1.45vw, 22px);
  border: 1px solid color-mix(in srgb, var(--line) 53%, var(--surface));
  border-radius: 15px;
  background: var(--surface);
  box-shadow: 0 3px 14px color-mix(in srgb, var(--ink) 4%, transparent);
}
/* 图标按模块而非位置配色，员工可见入口变化时仍能识别原模块。 */
.application-card[data-module="archive"] { --app-accent: color-mix(in srgb, #00a7a1 83%, var(--brand)); }
.application-card[data-module="meetings"] { --app-accent: color-mix(in srgb, #6964e2 78%, var(--brand)); }
.application-card[data-module="management"] { --app-accent: color-mix(in srgb, #a258d5 82%, var(--brand)); }
.application-card[data-module="data-intake"] { --app-accent: color-mix(in srgb, #4985a3 78%, var(--brand)); }
.portal-applications .application-card:is(:hover, :focus-visible) {
  background: color-mix(in srgb, var(--brand-soft) 36%, var(--surface));
  border-color: color-mix(in srgb, var(--app-accent) 54%, var(--line));
}
.portal-applications .application-icon {
  width: clamp(38px, 3.05vw, 46px);
  height: auto;
  aspect-ratio: 1;
  border-radius: 14px;
  color: var(--app-accent);
  background: color-mix(in srgb, var(--app-accent) 10%, var(--surface));
}
:root[data-theme="aurora"] .workspace-with-cards .application-card .application-icon {
  color: color-mix(in srgb, var(--app-accent) 63%, var(--ink));
  background: color-mix(in srgb, var(--app-accent) 17%, var(--surface));
}
.portal-applications .application-trailing { display: none; }
.workspace .portal-home-grid {
  flex: 0 0 auto;
  align-items: stretch;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 16px;
}
.workspace-tasks {
  display: grid;
  min-width: 0;
}
.workspace .portal-home-grid :deep(.portal-panel) {
  padding: clamp(15px, 1.4vw, 20px);
}
.workspace .portal-home-grid :deep(.portal-heading) {
  min-height: 44px;
  flex-wrap: wrap;
  gap: 8px 12px;
}
.workspace .portal-home-grid :deep(.portal-heading h2) {
  font-size: 1.13rem;
}
.workspace-news .portal-home-notice {
  color: var(--ink);
  border-color: var(--line);
}
.workspace-news .portal-home-notice:hover strong {
  color: var(--brand-hover);
}

/* 桌面四块卡片共享剩余空间，标题和常用操作留在卡片边缘。 */
@media (min-width: 1000px) and (min-height: 620px) {
  .workspace {
    display: flex;
    flex: 1;
    flex-direction: column;
    min-block-size: 0;
  }
  .workspace .welcome {
    gap: 12px;
    margin-bottom: 10px;
    padding: clamp(8px, 1.5dvh, 18px) clamp(14px, 2vw, 24px);
  }
  .calendar-leaf {
    min-width: 3.55rem;
  }
  .calendar-leaf strong {
    font-size: 1.62rem;
  }
  .workspace .welcome h1 {
    font-size: clamp(1.45rem, 2vw, 2.05rem);
  }
  .workspace .portal-home-grid {
    flex: 1;
    min-block-size: 0;
    align-content: start;
    grid-template-rows: repeat(2, minmax(0, auto));
    gap: clamp(8px, 1.5dvh, 16px);
  }
  .workspace-tasks {
    grid-template-rows: minmax(0, 1fr);
  }
  .workspace .portal-home-grid :deep(.portal-panel) {
    display: flex;
    flex-direction: column;
    min-block-size: 0;
    padding: clamp(9px, 1.25dvh, 16px) clamp(12px, 1.4vw, 20px);
  }
  .workspace .portal-home-grid :deep(.portal-heading) {
    flex: none;
    margin-bottom: 6px;
    min-height: 32px;
  }
  .workspace .portal-home-grid :deep(.workspace-panel-body) {
    flex: 1;
    min-block-size: 0;
    margin-inline: -3px;
    padding: 2px 3px;
    overflow: auto;
  }
  .workspace .portal-home-grid :deep(.empty-state-content) {
    flex-flow: row wrap;
    gap: 6px 9px;
    min-height: 0;
    padding: 8px 5px;
  }
  .workspace .portal-home-grid :deep(.empty-state-symbol) {
    width: 28px;
    height: 28px;
    margin: 0;
    border-radius: 7px;
  }
  .workspace .portal-home-grid :deep(.empty-state-symbol .p-icon) {
    width: 17px;
    height: 17px;
  }
  .workspace-tasks :deep(.portal-filters) {
    flex: none;
    margin-bottom: 4px;
  }
  .workspace-tasks :deep(.list-footer) {
    flex: none;
    margin-top: 2px;
    padding: 6px 0 0;
  }
  .workspace-tasks :deep(.portal-list-row),
  .workspace-news .portal-home-notice {
    padding-block: 8px;
  }
  .workspace .portal-home-grid :deep(.room-date) {
    flex: none;
  }
  .workspace .portal-home-grid :deep(.room-slots) {
    margin-top: 4px;
  }
  .workspace .portal-home-grid :deep(.room-slots-expanded) {
    max-height: none;
    overflow: visible;
    scrollbar-gutter: auto;
  }
  .shortcut-panel .office-sites {
    margin-top: 9px;
    padding-top: 7px;
  }
}
@media (min-width: 1000px) and (620px <= height < 720px) {
  .workspace .welcome {
    padding-block: 6px;
    margin-bottom: 8px;
  }
  .calendar-leaf {
    min-width: 3.2rem;
  }
  .calendar-leaf strong {
    font-size: 1.35rem;
  }
  .workspace .welcome h1 {
    font-size: 1.55rem;
  }
  .workspace .portal-home-grid :deep(.empty-state-content) {
    padding-block: 4px;
  }
  .workspace .portal-home-grid :deep(.room-date) {
    min-height: 36px;
  }
  .workspace .portal-home-grid :deep(.room-date > button) {
    min-height: 30px;
  }
}

/* 侧栏和字号设置均会改变实际可用列宽，断点按工作台内容区判定。 */
@container workspace (max-width: 58rem) {
  .workspace .portal-applications { grid-template-columns: repeat(auto-fit, minmax(40%, 1fr)); }
}
@container workspace (max-width: 54rem) {
  .workspace .portal-home-grid { grid-template-columns: minmax(0, 1fr); }
}
@container workspace (max-width: 34rem) {
  .workspace .welcome { flex-direction: row; gap: 13px; padding: 15px; }
  .workspace .portal-applications { gap: 10px; }
  .portal-applications .application-card { gap: 7px; padding: 10px 12px; }
  .portal-applications .application-icon { width: 2.25rem; border-radius: 10px; }
  .application-icon svg { width: 1.25rem; height: 1.25rem; }
  .portal-applications .application-copy h2 { font-size: 1rem; }
}

/* 卡片首页的日期、问候与布局切换在同一横幅内；窄屏可自然换行。 */
.workspace-with-cards .welcome {
  --welcome-start: var(--brand-soft);
  --welcome-end: color-mix(in srgb, var(--brand) 16%, var(--surface));
  min-height: clamp(78px, 11.2dvh, 112px);
  margin-bottom: clamp(14px, 2.4dvh, 22px);
  padding: clamp(13px, 2dvh, 20px) clamp(16px, 2.1vw, 29px);
  background: linear-gradient(100deg, var(--welcome-start), var(--welcome-end));
}
:root:is([data-theme="blue"], [data-theme="teal"], [data-theme="watercolor"]) .workspace-with-cards .welcome {
  --welcome-start: color-mix(in srgb, #b7e4f9 40%, var(--brand-soft));
  --welcome-end: color-mix(in srgb, #69e8cf 32%, var(--surface));
}
.workspace-with-cards .workspace-headline { gap: clamp(12px, 1.1vw, 18px); }
.workspace-with-cards .calendar-leaf {
  min-width: clamp(58px, 4.7vw, 80px);
  padding-block: 6px;
  border-color: transparent;
  border-radius: 12px;
  background: color-mix(in srgb, var(--surface) 89%, transparent);
}
.workspace-with-cards .calendar-leaf span {
  padding: 0;
  color: var(--brand-hover);
  background: transparent;
}
.workspace-with-cards .calendar-leaf strong { padding: 0; font-size: 1.72rem; }
.workspace-with-cards .greeting-copy { display: flex; flex-direction: column; }
.workspace-with-cards .welcome h1 { font-size: clamp(1.45rem, 1.32vw, 1.8rem); }
.workspace-with-cards .greeting-meta { order: 1; margin: 3px 0 0; }
.workspace-with-cards .workspace-layout-picker {
  border-color: transparent;
  background: color-mix(in srgb, var(--surface) 52%, transparent);
}

.shortcut-panel {
  container: shortcuts / inline-size;
}
.portal-site-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(min(100%, 4.7rem), 1fr));
  gap: 10px 6px;
  margin: 0;
  padding: 0;
  list-style: none;
}
.portal-site {
  display: grid;
  justify-items: center;
  align-content: start;
  gap: 5px;
  padding: 3px;
  border-radius: var(--radius-control);
  color: var(--ink);
  text-align: center;
}
.portal-site strong {
  font-size: .89rem;
  line-height: 1.4;
  font-weight: 600;
  overflow-wrap: anywhere;
}
.portal-site:is(:hover, :focus-visible) .portal-site-icon {
  border-color: currentColor;
  box-shadow: var(--shadow-panel);
}
.portal-site:hover { color: var(--brand-hover); }
.shortcut-panel :is(a, button, [role="tabpanel"]):focus-visible {
  outline: 2px solid var(--brand);
  outline-offset: 2px;
}
.portal-site-icon {
  display: grid;
  place-items: center;
  width: clamp(42px, 3.2rem, 56px);
  aspect-ratio: 1;
  border: 1px solid color-mix(in srgb, currentColor 14%, transparent);
  border-radius: 12px;
  font-size: 1.42rem;
  font-weight: 650;
  color: var(--shortcut-accent, var(--brand));
  background: color-mix(in srgb, currentColor 13%, var(--surface));
}
/* 用主题语义色区分相邻入口；没有图标的网站显示名称首字。 */
.portal-site-grid li:nth-child(4n + 2) { --shortcut-accent: var(--warning); }
.portal-site-grid li:nth-child(4n + 3) { --shortcut-accent: var(--success); }
.portal-site-grid li:nth-child(4n) { --shortcut-accent: var(--danger); }
.portal-site-icon img {
  display: block;
  max-width: none;
  height: 1.8rem;
}
/* 横版企业标识仅在快捷入口展示左侧图形。 */
.portal-site-brand-mark {
  width: 1.44rem;
  overflow: hidden;
}
.office-sites {
  margin-top: 14px;
  padding-top: 12px;
  border-top: 1px solid var(--line);
}
.office-site-tabs {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 3px;
  padding: 3px;
  border-radius: 9px;
  background: var(--surface-muted);
}
.office-site-tabs button {
  min-width: 0;
  min-height: 32px;
  padding: 5px 2px;
  border: 0;
  border-radius: 7px;
  background: transparent;
  color: var(--text-secondary);
  line-height: 1.4;
  font-size: .92rem;
}
.office-site-tabs button:hover {
  color: var(--brand-hover);
}
.office-site-tabs button[aria-selected="true"] {
  background: var(--surface);
  color: var(--brand-hover);
  font-weight: 650;
  box-shadow: 0 1px 3px color-mix(in srgb, var(--ink) 14%, transparent);
}
/* 短列表自然收紧，超出可视高度时只滚动当前分组。 */
.office-site-panels {
  margin-top: 7px;
}
.office-site-panel {
  min-inline-size: 0;
  max-block-size: clamp(7.8rem, 16dvh, 10rem);
  overflow-y: auto;
  overscroll-behavior-y: contain;
  scrollbar-gutter: stable;
}
.office-site-links {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  align-content: start;
  gap: 2px 12px;
  margin: 0;
  padding: 3px;
  list-style: none;
}
.office-site-links a {
  display: flex;
  align-items: center;
  gap: 9px;
  min-height: 35px;
  padding: 5px 7px;
  border-radius: var(--radius-control);
  color: var(--ink);
  font-size: .94rem;
  line-height: 1.45;
}
.office-site-links a:is(:hover, :focus-visible) {
  background: var(--brand-soft);
  color: var(--brand-hover);
}
.office-site-icon {
  display: grid;
  flex: none;
  place-items: center;
  width: 1.5rem;
  height: 1.5rem;
  border-radius: 5px;
  color: color-mix(in srgb, var(--site-accent) 82%, var(--ink));
  background: color-mix(in srgb, var(--site-accent) 12%, var(--surface));
  font-size: .84rem;
  font-weight: 650;
}
.office-site-icon:has(img) { background: transparent; }
.office-site-icon img { display: block; width: 1.38rem; height: 1.38rem; object-fit: contain; }
.office-brand-mark { width: 1.1rem; overflow: hidden; }
.office-brand-mark img { width: auto; max-width: none; }
.office-site-name { overflow-wrap: anywhere; }
.site-group-empty {
  margin: 0;
  padding: 12px 10px;
  color: var(--text-secondary);
  font-size: .92rem;
}
@container shortcuts (max-width: 23rem) {
  .office-site-links { gap: 2px; }
  .office-site-links a { gap: 6px; padding-inline: 4px; }
}

/* 桌面待办占左侧整行，日程和公告在其下并排，快捷入口独占右栏。 */
@container workspace (min-width: 960px) {
  .workspace-with-cards .portal-home-grid {
    flex: none;
    block-size: clamp(430px, 59dvh, 650px);
    grid-template-areas:
      "tasks tasks shortcuts"
      "rooms news  shortcuts";
    grid-template-columns: repeat(2, minmax(0, 1fr)) minmax(0, 1.1fr);
    grid-template-rows: minmax(0, 3fr) minmax(0, 2fr);
    gap: clamp(14px, 1.2vw, 22px);
  }
  .workspace-with-cards .workspace-tasks {
    grid-area: tasks;
    min-block-size: 0;
    grid-template-rows: minmax(0, 1fr);
  }
  .workspace-with-cards .workspace-news { grid-area: news; }
  .workspace-with-cards .portal-home-grid :deep(.room-schedule) { grid-area: rooms; align-self: stretch; }
  .workspace-with-cards .shortcut-panel { grid-area: shortcuts; }
  .workspace-with-cards .portal-home-grid :deep(.portal-panel) {
    display: flex;
    flex-direction: column;
    min-width: 0;
    min-height: 0;
    padding: clamp(14px, 1.25vw, 22px);
    border-radius: 15px;
  }
  .workspace-with-cards .portal-home-grid :deep(.workspace-panel-body) {
    min-block-size: 0;
    overflow: auto;
  }
  .workspace-with-cards .shortcut-panel > .workspace-panel-body {
    display: flex;
    flex: 1;
    flex-direction: column;
  }
  .workspace-with-cards .shortcut-panel .portal-site-grid {
    flex: none;
    grid-template-columns: repeat(3, minmax(0, 1fr));
    gap: clamp(8px, 1.4dvh, 16px) 8px;
    max-block-size: clamp(10rem, 22dvh, 15rem);
    padding: 5px;
    margin-block: 8px;
    overflow-y: auto;
  }
  .workspace-with-cards .portal-site { gap: 7px; }
  .workspace-with-cards .portal-site-icon { width: clamp(2.85rem, 5.4dvh, 3.7rem); }
  .workspace-with-cards .office-sites,
  .workspace-with-cards .office-site-panels {
    display: flex;
    flex: 1;
    flex-direction: column;
    min-block-size: 0;
  }
  .workspace-with-cards .office-site-tabs { flex: none; }
  .workspace-with-cards .office-site-panel { min-block-size: 0; max-block-size: none; }
}
</style>
