<script setup lang="ts">
import ConfirmedDateField from "../components/ConfirmedDateField.vue";
import RichTextEditor from "./RichTextEditor.vue";
import MarkdownImageEditor from "./MarkdownImageEditor.vue";
import AnnouncementLetter from "./AnnouncementLetter.vue";
import AnnouncementReader from "./AnnouncementReader.vue";
import { markdownImageKeys, markdownImageUploads, type MarkdownImageDraft } from "./markdownImages";
import AnnouncementReadership from "./AnnouncementReadership.vue";
import ListFilters from "./ListFilters.vue";
import { recentWeekFilters } from "./listDates";
import EmptyState from "./EmptyState.vue";
import { computed, inject, onMounted, onUnmounted, reactive, ref } from "vue";
import { api, can, profile, query, COLLECTION, mutate, type Page } from "./api";
import { announcementHref, hasReadership, type Announcement, portalParams, portalTime, visitAnnouncement } from "./portal";
import Icon from "../preview/PlatformIcon.vue";
/** 管理与员工详情复用同一信纸呈现，读取接口仍按权限分开。 */
const props = defineProps<{ manage?: boolean }>();
/** 平台按完整路由挂载页面。仅在当前用户的列表历史项保留筛选和分页，正文每次重新鉴权。 */
const detailId = portalParams().get("id");
const snapshot = history.state?.announcementList;
const restored = snapshot?.user === profile.value?.user.id && snapshot?.manage === !!props.manage ? snapshot : null;
const listFilters = ref<Record<string, string>>(restored?.filters ?? recentWeekFilters("published"));
const rows = ref<Announcement[]>([]),
  selected = ref<Announcement | null>(null),
  total = ref(0),
  page = ref<number>(restored?.page ?? 1),
  view = ref<"CURRENT" | "EXPIRED" | "READ" | "CREATED">(restored?.view ?? "CURRENT"),
  busy = ref(false),
  error = ref(""),
  editing = ref(false);
const departments = ref<{ id: string; name: string }[]>([]);
/** 管理员打开统计时保留原列表页或公告详情。 */
const readershipTarget = ref<Announcement | null>(null);
/** 员工列表与管理台均使用既有维护权限，提交固定走管理接口。 */
const canPublish = computed(() => can("PLATFORM.ANNOUNCEMENTS_MANAGE"));
const askPassword =
  inject<(title: string) => Promise<string | null>>("askPassword")!;
/** 本地时间控件提交时显式转换为ISO时刻，后端不猜测时区。 */
const form = reactive({
  title: "",
  category: "通知公告",
  body: "",
  state: "DRAFT",
  scope: "COMPANY",
  validFrom: "",
  validUntil: "",
  pinned: false,
  requireSignature: false,
  departmentIds: [] as string[],
});
const prefix = () =>
  props.manage ? "/admin/portal/announcements" : "/portal/announcements";
/** 历史正文沿用原编辑方式，以保留原有的样式和字面标点。 */
const markdown = computed(() => !selected.value || selected.value.contentFormat === "MARKDOWN");
const images = ref<MarkdownImageDraft[]>([]);
const preparing = ref(false);
const imageBase = computed(() => selected.value ? `/api/v1${prefix()}/${selected.value.id}/images` : undefined);
function localTime(value: string) {
  const d = new Date(value);
  return new Date(d.getTime() - d.getTimezoneOffset() * 60000)
    .toISOString()
    .slice(0, 16);
}
async function load() {
  busy.value = true;
  error.value = "";
  try {
    const data = await api<Page<Announcement>>(
      `${prefix()}?${query({ page: page.value, pageSize: 10, view: view.value, ...listFilters.value })}`,
    );
    rows.value = data.items;
    total.value = data.total;
  } catch (e) {
    error.value = (e as Error).message;
  } finally {
    busy.value = false;
  }
}
/** 先保存来源页的查询条件，浏览器后退、确认阅读和页内返回均可以恢复。 */
function open(id: string) {
  history.replaceState({
    ...history.state,
    announcementList: {
      user: profile.value?.user.id, manage: !!props.manage, view: view.value,
      page: page.value, filters: { ...listFilters.value },
    },
  }, "");
  visitAnnouncement(id, props.manage ? "manage" : "list");
}
/** 仅本站点击进入的公告使用后退，新标签页或直接访问时保留站内返回路径。 */
function back() {
  if (detailId && history.state?.announcementFrom) {
    history.back();
  } else if (detailId) {
    location.replace(props.manage ? "#/portal-admin?tab=announcements" : "#/announcements");
  } else {
    selected.value = null;
    editing.value = false;
  }
}
function markRead(id: string) {
  const row = rows.value.find((item) => item.id === id);
  if (row) row.viewed = true;
}
function confirmed(event: Event) {
  markRead((event as CustomEvent<string>).detail);
}
onMounted(() => window.addEventListener("announcement-confirmed", confirmed));
onUnmounted(() => window.removeEventListener("announcement-confirmed", confirmed));
/** 只有当前公告默认查最近一周，便于从其他页签找回较早公告与草稿。 */
function switchView(next: typeof view.value) {
  if (view.value === next) return;
  listFilters.value = next === "CURRENT" ? recentWeekFilters("published") : {};
  view.value = next;
  page.value = 1;
  void load();
}
async function edit(item?: Announcement) {
  if (!canPublish.value || busy.value || (item && !props.manage)) return;
  busy.value = true;
  error.value = "";
  try {
    selected.value = item
      ? await api<Announcement>(`${prefix()}/${item.id}`)
      : null;
    const current = selected.value;
    images.value = [];
    Object.assign(form, {
      title: current?.title || "",
      category: current?.category || "通知公告",
      body: current?.body || "",
      state: current?.state || "DRAFT",
      scope: current?.scope || "COMPANY",
      validFrom: localTime(current?.validFrom || new Date().toISOString()),
      validUntil: current?.validUntil ? localTime(current.validUntil) : "",
      pinned: current?.pinned || false,
      requireSignature: false,
      departmentIds: current?.departmentIds || [],
    });
    departments.value = (
      await api<{ items: typeof departments.value }>(
        "/admin/portal/departments",
      )
    ).items;
    editing.value = true;
    window.scrollTo(0, 0);
  } catch (e) {
    error.value = (e as Error).message;
  } finally {
    busy.value = false;
  }
}
/** 取消密码验证保留编辑内容；提交失败保留输入和原版本供刷新核对。 */
async function save() {
  if (!canPublish.value || busy.value || preparing.value) return;
  if (!form.body.trim()) {
    error.value = "请填写公告正文。";
    return;
  }
  busy.value = true;
  error.value = "";
  try {
    const password = await askPassword("保存公告及发布范围");
    if (password === null) return;
    const body = {
      ...form,
      requireSignature: form.category === "制度通知" && form.state === "PUBLISHED" && form.requireSignature,
      validFrom: new Date(form.validFrom).toISOString(),
      validUntil: form.validUntil
        ? new Date(form.validUntil).toISOString()
        : null,
      departmentIds: form.scope === "COMPANY" ? [] : form.departmentIds,
    };
    if (markdown.value) {
      const references = markdownImageKeys(form.body, true);
      Object.assign(body, {
        contentFormat: "MARKDOWN",
        imageKeys: (selected.value?.imageKeys ?? []).filter((id) => references.has(id)),
        images: markdownImageUploads(form.body, images.value, true),
      });
    }
    const saved = await mutate<Announcement>(
      `/admin/portal/announcements${selected.value ? "/" + selected.value.id : ""}`,
      selected.value ? "PUT" : "POST",
      body,
      selected.value?.id || COLLECTION,
      "PORTAL_ANNOUNCEMENT",
      "SAVE_ANNOUNCEMENT",
      password,
      selected.value?.rowVersion,
    );
    editing.value = false;
    if (!props.manage || !detailId) {
      open(saved.id);
      return;
    }
    selected.value = saved;
    window.scrollTo(0, 0);
  } catch (e) {
    error.value = (e as Error).message;
  } finally {
    busy.value = false;
  }
}
onMounted(async () => {
  if (!detailId) return load();
  if (!props.manage) return;
  busy.value = true;
  try {
    selected.value = await api<Announcement>(`${prefix()}/${encodeURIComponent(detailId)}`);
  } catch (e) {
    error.value = (e as Error).message;
  } finally {
    busy.value = false;
  }
});
</script>
<template>
  <AnnouncementReader v-if="detailId && !manage" :id="detailId" @close="back" />
  <section v-else class="portal-announcements" :class="{ 'announcement-preview': detailId && !editing }">
    <div class="portal-heading">
      <template v-if="detailId && !editing">
        <button class="text-button announcement-back" @click="back"><Icon name="chevron" :size="16" />返回公告列表</button>
        <div v-if="selected" class="notice-actions">
          <button v-if="hasReadership(selected)" class="text-button" @click="readershipTarget = selected">阅读统计</button>
          <button class="secondary" :disabled="busy" @click="edit(selected)">编辑公告</button>
        </div>
      </template>
      <template v-else>
        <h1>{{ editing ? (selected ? "编辑公告" : "发布公告") : manage ? "公告管理" : "通知公告" }}</h1>
        <a v-if="canPublish && !manage && !editing" class="secondary" href="#/portal-admin?tab=announcements">公告管理</a>
        <button v-if="canPublish && !editing" type="button" class="primary announcement-publish" :disabled="busy" @click="edit()">
          <Icon name="plus" :size="17" />{{ manage ? "新建公告" : "发布公告" }}
        </button>
        <button v-if="editing" class="secondary" :disabled="busy || preparing" @click="back">返回列表</button>
      </template>
    </div>
    <p v-if="error" class="form-error" role="alert">{{ error }}</p>
    <form v-if="editing" class="panel portal-form" @submit.prevent="save">
      <label
        >公告标题<input v-model="form.title" maxlength="200" required
      /></label>
      <div class="portal-form-grid">
        <label
          >分类<select v-model="form.category">
            <option>通知公告</option>
            <option>公司动态</option>
            <option>制度通知</option>
          </select></label
        ><label
          >状态<select v-model="form.state">
            <option value="DRAFT">草稿</option>
            <option value="PUBLISHED">发布</option>
            <option value="WITHDRAWN">撤下</option>
          </select></label
        >
      </div>
      <MarkdownImageEditor v-if="markdown"
        v-model="form.body" v-model:images="images" v-model:preparing="preparing"
        label="正文" :rows="10" :limit="10000" placeholder="使用 Markdown 编写公告正文"
        :disabled="busy" :image-base="imageBase" :image-keys="selected?.imageKeys" numbered
      />
      <RichTextEditor v-else v-model="form.body" label="正文" :rows="10" :limit="10000" required placeholder="请输入公告正文" />
      <div class="portal-form-grid">
        <label
          >展示开始<ConfirmedDateField
            type="datetime-local"
            v-model="form.validFrom"
            required /></label
        ><label
          >展示结束（可选）<ConfirmedDateField
            type="datetime-local"
            v-model="form.validUntil" /></label
        ><label
          >发布范围<select v-model="form.scope">
            <option value="COMPANY">全公司</option>
            <option value="DEPARTMENTS">指定部门</option>
          </select></label
        ><label class="portal-check"
          ><input v-model="form.pinned" type="checkbox" />置顶展示</label
        >
      </div>
      <label v-if="form.category === '制度通知' && form.state === 'PUBLISHED'" class="portal-check">
        <input v-model="form.requireSignature" type="checkbox" />要求员工签收本版，并保存本次应签收名单
      </label>
      <fieldset v-if="form.scope === 'DEPARTMENTS'" class="portal-departments">
        <legend>选择部门（不自动包含下级部门）</legend>
        <label v-for="d in departments" :key="d.id" class="portal-check"
          ><input
            v-model="form.departmentIds"
            type="checkbox"
            :value="d.id"
          />{{ d.name }}</label
        >
      </fieldset>
      <div class="portal-actions">
        <button type="button" class="secondary" :disabled="busy || preparing" @click="editing = false">
          取消</button
        ><button class="primary" :disabled="busy || preparing">保存公告</button>
      </div>
    </form>
    <template v-else-if="detailId">
      <AnnouncementLetter v-if="selected" :item="selected" manage />
      <p v-else-if="busy" role="status" class="muted">正在加载公告…</p>
    </template>
    <section v-else class="panel portal-panel">
      <nav v-if="!manage" class="module-tabs" aria-label="公告范围">
        <button
          v-for="(label, code) in {
            CURRENT: '当前公告',
            EXPIRED: '历史公告',
            READ: '已读公告',
            CREATED: '我创建的',
          }"
          :key="code"
          type="button"
          :class="{ selected: view === code }"
          :aria-pressed="view === code"
          :disabled="busy"
          @click="switchView(code)"
        >
          {{ label }}
        </button>
      </nav>
      <ListFilters
        :key="view"
        :class="{ 'managed-announcement-filters': manage }"
        :fields="[
          { key: 'keyword', label: '公告标题' },
          {
            key: 'category',
            label: '公告类型',
            applyOnChange: !manage,
            options: {
              通知公告: '通知公告',
              公司动态: '公司动态',
              制度通知: '制度通知',
            },
          },
          { key: 'publisher', label: '发布人' },
          { key: 'published', label: '发布日期', type: 'date' },
          ...(manage
            ? [
                {
                  key: 'state',
                  label: '公告状态',
                  options: {
                    DRAFT: '草稿',
                    PUBLISHED: '已发布',
                    WITHDRAWN: '已撤下',
                  },
                },
              ]
            : []),
        ]"
        :values="listFilters"
        :busy="busy"
        @apply="
          listFilters = $event;
          page = 1;
          load();
        "
      />
      <p
        v-if="!manage && !error"
        class="announcement-query-status muted"
        role="status"
      >
        {{
          busy
            ? "正在查询公告…"
            : `${listFilters.category ? listFilters.category + " · " : ""}共 ${total} 条公告`
        }}
      </p>
      <article v-for="item in rows" :key="item.id" class="portal-notice-row">
        <a class="portal-notice-open" :href="announcementHref(item.id, manage)" @click.exact.prevent="open(item.id)">
          <span class="notice-summary">
            <strong><span v-if="item.pinned" class="portal-pin">置顶</span>{{ item.title }}</strong>
            <span class="portal-meta">
              <span>{{ item.category }}</span>
              <span v-if="item.publisherName">{{ item.publisherName }}</span>
              <span v-if="item.publisherDepartment">{{ item.publisherDepartment }}</span>
              <span class="announcement-owner" :class="{ mine: item.isCreator }">{{ item.isCreator ? "我创建的" : "他人创建的" }}</span>
            </span>
          </span>
          <span class="notice-tracking">
            <span v-if="!manage && view !== 'CREATED'" class="announcement-read-state" :class="{ unread: !item.viewed }">
              {{ item.viewed ? "已读" : "未读" }}
            </span>
            <span v-if="manage || view === 'CREATED'">{{
              { DRAFT: "草稿", PUBLISHED: "已发布", WITHDRAWN: "已撤下" }[
                item.state
              ]
            }}</span>
            <span v-if="!manage && view === 'EXPIRED'">已到期</span>
            <time v-if="item.publishedAt" :datetime="item.publishedAt">{{ portalTime(item.publishedAt) }}</time>
            <span v-else>尚未发布</span>
          </span>
        </a>
        <div v-if="manage" class="notice-actions">
          <button v-if="hasReadership(item)" class="text-button" @click="readershipTarget = item">阅读统计</button>
          <button class="text-button" @click="edit(item)">编辑</button>
        </div>
      </article>
      <EmptyState
        v-if="!rows.length && !busy && !error"
        icon="bell"
        :title="
          Object.values(listFilters).some(Boolean)
            ? '没有符合筛选条件的公告'
            : view === 'READ'
              ? '暂无已读公告'
              : view === 'EXPIRED'
                ? '暂无历史公告'
                : view === 'CREATED' ? '暂无我创建的公告' : '暂无公告'
        "
      />
      <footer class="list-footer">
        <button
          type="button"
          class="secondary list-refresh"
          :disabled="busy"
          @click="load()"
        >
          刷新列表
        </button>
        <div class="list-pagination">
          <span>共 {{ total }} 条</span
          ><button
            class="secondary"
            :disabled="page === 1 || busy"
            @click="
              page--;
              load();
            "
          >
            上一页</button
          ><span>{{ page }}</span
          ><button
            class="secondary"
            :disabled="page * 10 >= total || busy"
            @click="
              page++;
              load();
            "
          >
            下一页
          </button>
        </div>
      </footer>
    </section>
    <AnnouncementReadership v-if="readershipTarget" :announcement="readershipTarget" manage @close="readershipTarget = null" />
  </section>
</template>

<style scoped>
.announcement-publish {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding-inline: 16px;
  white-space: nowrap;
}
.portal-notice-open { text-decoration: none; }
.announcement-preview { width: min(100%, 1120px); margin-inline: auto; }
.announcement-preview .portal-heading { flex-wrap: wrap; }
/* 管理端将标签置于控件上方，窄屏时按整列换行。 */
.platform-shell .managed-announcement-filters {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(148px, 100%), 1fr));
  align-items: end;
  gap: 14px;
  padding: 16px;
  margin-bottom: 12px;
  border: 1px solid var(--line);
  border-radius: 10px;
  background: var(--surface-muted);
}
.platform-shell .managed-announcement-filters :deep(.list-filter-field) {
  display: grid;
  gap: 7px;
  min-width: 0;
}
.managed-announcement-filters :deep(.list-filter-field :is(input, select)) {
  width: 100%;
  min-width: 0;
}
.announcement-query-status {
  margin: 8px 0 10px;
  font-size: 13px;
}
@media (max-width: 660px) {
  .portal-announcements > .portal-form {
    margin-block: 16px;
    padding: 16px;
  }
  .portal-form-grid { grid-template-columns: minmax(0, 1fr); gap: 14px; }
}
</style>
