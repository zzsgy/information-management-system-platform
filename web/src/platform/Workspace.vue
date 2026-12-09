<script setup lang="ts">
import EmptyState from "./EmptyState.vue";
import { computed, defineAsyncComponent, onActivated, onDeactivated, ref } from "vue";
import Icon from "../preview/PlatformIcon.vue";
import { api, profile } from "./api";
import {
  type Announcement,
  type Site,
  portalTime,
  productionMonitorSummary,
  siteCategories,
} from "./portal";
import PortalTasks from "./PortalTasks.vue";
import WorkspaceRoomSchedule from "./WorkspaceRoomSchedule.vue";
import HomeQuote from "./HomeQuote.vue";
import type { HomeQuotePreferences } from "./homeQuotePreferences";
import biolinkLogo from "./assets/biolink-logo.png";
import dingtalkIcon from "./assets/dingtalk-site-icon.png";
import { siteIconForHost } from "./siteIcons";
const AnnouncementReader = defineAsyncComponent(() => import("./AnnouncementReader.vue"));
const props = defineProps<{
  applications: { code: string; name: string; icon: string }[];
  layout: "cards" | "sidebar";
  /** 当前会话读取到的本人首页词设置。 */
  quotePreferences: HomeQuotePreferences | null;
}>();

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
  drive: "共享资料，有序协作",
  archive: "档案查询、审批与借还",
  meetings: "预约会议室，处理参会邀请",
  "data-intake": "数据源、映射与同步任务",
  management: "组织、权限与运行维护",
  "production-monitor": productionMonitorSummary,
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
        <HomeQuote v-if="profile" :key="profile.user.id" :preferences="quotePreferences" :user-id="profile.user.id" />
      </section>
      <p v-if="error" class="form-error" role="alert">{{ error }}</p>
    </div>

    <nav
      v-if="props.layout === 'cards' && applications.length"
      class="application-grid portal-applications"
      aria-label="我的应用"
    >
      <component
        :is="item.code === 'production-monitor' ? 'div' : 'a'"
        v-for="item in applications"
        :key="item.code"
        class="application-card"
        :data-module="item.code"
        :href="item.code === 'production-monitor' ? undefined : '#/' + item.code"
      >
        <div class="application-copy">
          <h2>
            <span>{{ item.name }}</span>
            <small v-if="item.code === 'production-monitor'" class="app-planned-tag">规划中</small>
          </h2>
          <p v-if="descriptions[item.code]">{{ descriptions[item.code] }}</p>
        </div>
        <span class="application-icon" aria-hidden="true"
          ><Icon :name="item.icon" :size="22"
        /></span>
      </component>
    </nav>
    <div class="portal-home-grid">
      <div class="workspace-column workspace-main-column">
        <div class="workspace-tasks"><PortalTasks compact /></div>
        <div class="workspace-split">
          <WorkspaceRoomSchedule />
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
        </div>
        <section class="panel portal-panel planned-panel community-panel" aria-labelledby="community-title">
          <div class="planned-heading">
            <h2 id="community-title"><Icon name="message" :size="18" />百林社区</h2>
            <a class="text-button" href="#/community">进入同事圈 <Icon name="arrow" :size="15" /></a>
          </div>
          <div class="planned-showcase">
            <p class="planned-summary">在同事圈交流近况和技术问题，参与社区投票，或在博客圈分享长篇文章。</p>
            <ul class="planned-feature-tags" aria-label="社区功能">
              <li><a href="#/community?section=polls">进入投票</a></li>
              <li><a href="#/community?section=blogs">进入博客圈</a></li>
            </ul>
          </div>
        </section>
      </div>
      <div class="workspace-column workspace-side-column">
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
        <section class="panel portal-panel planned-panel software-panel" aria-labelledby="software-library-title">
          <div class="planned-heading">
            <h2 id="software-library-title"><Icon name="download" :size="18" />驱动与软件库</h2>
            <span class="planned-status-pill">规划中</span>
          </div>
          <div class="planned-showcase">
            <p class="planned-summary">集中上传保存与分发企业内网驱动及常用办公软件，按硬件与系统版本规范归档。</p>
            <ul class="planned-feature-tags" aria-label="规划分类">
              <li>办公打印与条码外设</li>
              <li>实验与生产仪器驱动</li>
              <li>必备客户端内网直装</li>
            </ul>
          </div>
        </section>
      </div>
    </div>
    <AnnouncementReader v-if="readerId" :id="readerId" @read="markRead" @close="readerId = ''" />
  </div>
</template>

<style scoped>
.workspace {
  container: workspace / inline-size;
  display: flex;
  flex-direction: column;
  gap: 16px;
  min-width: 0;
}
.workspace .welcome {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 12px 24px;
  min-height: 84px;
  margin: 0;
  padding: 16px clamp(14px, 2vw, 24px);
  border: 1px solid var(--line);
  border-radius: 14px;
  background: linear-gradient(108deg, var(--surface), var(--brand-soft));
}
/* 浅蓝与青色主题沿用原欢迎栏的水绿色，首页词继续位于栏内右侧。 */
html[data-theme="blue"] .workspace .welcome,
html[data-theme="teal"] .workspace .welcome,
html[data-theme="watercolor"] .workspace .welcome {
  background: linear-gradient(108deg, color-mix(in srgb, #b7e4f9 45%, var(--brand-soft)), color-mix(in srgb, #69e8cf 32%, var(--surface)));
}
.workspace-headline {
  display: flex;
  align-items: center;
  gap: 16px;
  min-width: 0;
}
.calendar-leaf {
  flex: none;
  display: grid;
  align-content: center;
  justify-items: center;
  width: 50px;
  min-height: 50px;
  color: var(--ink);
  background: var(--surface);
  border: 1px solid var(--line);
  border-radius: 11px;
  font-variant-numeric: tabular-nums;
  line-height: 1.15;
}
.calendar-leaf span { color: var(--brand-hover); font-size: .78rem; font-weight: 600; }
.calendar-leaf strong { font-size: 1.35rem; }
.greeting-copy { min-width: 0; display: flex; flex-direction: column; }
.greeting-meta {
  order: 1;
  display: flex;
  flex-wrap: wrap;
  gap: 4px 10px;
  margin-top: 3px;
  color: var(--text-secondary);
  font-size: .85rem;
}
.workspace .welcome h1 {
  margin: 0;
  color: var(--ink);
  font-size: clamp(1.2rem, 1.4vw, 1.55rem);
  line-height: 1.35;
  overflow-wrap: anywhere;
}

.workspace .portal-applications {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(100%, 11.2rem), 1fr));
  gap: 12px;
  max-width: none;
  margin: 0;
}
.portal-applications .application-card {
  --app-accent: var(--brand);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  min-width: 0;
  min-height: 86px;
  padding: 14px 16px;
  border: 1px solid var(--line);
  border-radius: 13px;
  background: var(--surface);
  box-shadow: var(--shadow-panel);
  color: var(--ink);
}
.portal-applications .application-card h2 {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
  margin: 0;
  font-size: 1rem;
  line-height: 1.45;
}
.app-planned-tag {
  padding: 1px 6px;
  border-radius: 99px;
  background: color-mix(in srgb, var(--success) 13%, var(--surface));
  color: var(--success);
  font-size: .72rem;
  font-weight: 600;
  line-height: 1.4;
}
.portal-applications .application-card p { display: block; margin: 4px 0 0; font-size: .82rem; line-height: 1.5; }
.application-copy { min-width: 0; overflow-wrap: anywhere; }
.application-card[data-module="archive"] { --app-accent: #0284c7; }
.application-card[data-module="meetings"] { --app-accent: #7666b7; }
.application-card[data-module="data-intake"] { --app-accent: #6366d9; }
.application-card[data-module="management"] { --app-accent: #bd720b; }
.application-card[data-module="production-monitor"] {
  --app-accent: var(--success);
  background: linear-gradient(135deg, var(--surface) 38%, color-mix(in srgb, var(--success) 7%, var(--surface)));
  border-color: color-mix(in srgb, var(--success) 32%, var(--line));
  transform: none;
  cursor: default;
}
.portal-applications a:is(:hover, :focus-visible) {
  border-color: var(--brand);
  background: color-mix(in srgb, var(--surface) 80%, var(--brand-soft));
}
.portal-applications .application-icon {
  display: grid;
  place-items: center;
  flex: none;
  width: 40px;
  height: 40px;
  border-radius: 10px;
  background: color-mix(in srgb, var(--app-accent) 12%, var(--surface));
  color: color-mix(in srgb, var(--app-accent) 80%, var(--ink));
}

/* 两列独立排列。待办与会议可随内容增长，无需给另一列预留相同的行高。 */
.workspace .portal-home-grid {
  display: grid;
  grid-template-columns: minmax(0, 7.3fr) minmax(0, 4.7fr);
  align-items: stretch;
  gap: 16px;
}
.workspace-column {
  display: flex;
  flex-direction: column;
  gap: 16px;
  min-width: 0;
}
.workspace-split {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  align-items: stretch;
  gap: 16px;
}
.workspace .portal-home-grid :deep(.portal-panel) {
  min-width: 0;
  margin: 0;
  padding: 17px clamp(14px, 1.35vw, 20px);
  border: 1px solid var(--line);
  border-radius: 14px;
  background: var(--surface);
  box-shadow: var(--shadow-panel);
}
.workspace .portal-home-grid :deep(.portal-heading) { flex-wrap: wrap; gap: 8px 12px; margin-bottom: 10px; }
.workspace .portal-home-grid :deep(.portal-heading h2),
.workspace .planned-panel h2 { color: var(--ink); font-size: 1.04rem; font-weight: 650; }
.workspace .portal-home-grid :deep(.empty-state-content) { padding: 18px 10px; min-height: 0; }
.workspace .portal-home-grid :deep(.empty-state-symbol) { width: 32px; height: 32px; margin: 0; }

.planned-panel {
  --planned-accent: var(--brand);
  display: flex;
  flex-direction: column;
  gap: 11px;
}
.community-panel { --planned-accent: var(--brand); }
.software-panel { flex-grow: 1; }
.planned-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
}
.planned-panel h2 { display: flex; align-items: center; gap: 8px; margin: 0; }
.planned-panel h2 .p-icon { color: var(--planned-accent); }
.planned-status-pill {
  padding: 2px 9px;
  border-radius: 99px;
  background: var(--surface-muted);
  border: 1px solid var(--line);
  color: var(--text-secondary);
  font-size: .76rem;
  font-weight: 600;
}
.planned-showcase {
  display: flex;
  flex-direction: column;
  justify-content: center;
  gap: 10px;
  flex: 1;
  padding: 13px 14px;
  border: 1px dashed color-mix(in srgb, var(--planned-accent) 24%, var(--line));
  border-radius: 10px;
  background: color-mix(in srgb, var(--surface-muted) 65%, var(--surface));
}
.planned-summary {
  margin: 0;
  color: var(--text-secondary);
  font-size: .86rem;
  line-height: 1.55;
}
.planned-feature-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 7px;
  margin: 0;
  padding: 0;
  list-style: none;
}
.planned-feature-tags li {
  padding: 3px 10px;
  border: 1px solid var(--line);
  border-radius: 7px;
  background: var(--surface);
  color: var(--ink);
  font-size: .8rem;
  font-weight: 500;
}
@container workspace (max-width: 63rem) {
  .workspace .portal-home-grid { grid-template-columns: minmax(0, 1fr); }
  .workspace-column { display: contents; }
  .workspace-tasks { order: 1; }
  .workspace-split { order: 2; }
  .shortcut-panel { order: 3; }
  .community-panel { order: 4; }
  .software-panel { order: 5; }
}
@container workspace (max-width: 40rem) {
  .workspace-split { grid-template-columns: minmax(0, 1fr); }
  .workspace .portal-applications { grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 8px; }
  .portal-applications .application-card { padding: 10px; min-height: 70px; }
  .portal-applications .application-icon { width: 30px; height: 30px; }
  .portal-applications .application-icon svg { width: 17px; height: 17px; }
}
</style>
<style scoped src="./workspacePanels.css"></style>
