<script setup lang="ts">
import { ref, shallowRef } from "vue";
import DocumentText from "./PartyText.vue";
import AnnouncementBody from "./AnnouncementBody.vue";
import {
  decodeNotice,
  encodeNotice,
  sourceWithPictures,
} from "./announcementFormat";
import { richMarkup } from "./formattedText";
import {
  markdownImageKeys,
  renderMarkdownWithImages,
  type MarkdownImageDraft,
} from "./markdownImages";

/** 只在编辑公告时创建。未改动正文的保存直接沿用原文、格式与图片编号。 */
const props = defineProps<{
  value: string;
  legacy?: boolean;
  imageBase?: string;
  imageKeys?: string[];
  disabled: boolean;
}>();
const preparing = defineModel<boolean>("preparing", { required: true });
const editor = ref<InstanceType<typeof DocumentText>>();
const issue = ref("");
const changed = ref(false);
const original = props.legacy
  ? undefined
  : decodeNotice(props.value, props.imageKeys);
const permitted = props.imageKeys ?? [];
/** 旧版图文先通过原渲染器，防止将用户 HTML 或远程图片交给编辑器。
 * 含代码或表格的 Markdown 保留原文，避免导入时丢失不支持的结构。
 */
function importBody() {
  if (original || !props.value) return;
  if (props.legacy) return richMarkup(props.value);
  const html = renderMarkdownWithImages(
    props.value,
    (id) => {
      return permitted.includes(id) ? props.imageBase + "/" + id : undefined;
    },
    true,
  );
  if (/<(?:table|pre|code|hr)\b/.test(html)) return;
  return html;
}
const initialMarkup = importBody();
const sourceMode =
  !!props.value && !props.legacy && !original && !initialMarkup;
const initial = sourceMode
  ? sourceWithPictures(
      props.value,
      permitted.filter((id) => markdownImageKeys(props.value, true).has(id)),
    )
  : original;
const previous = initial?.keys ?? permitted;
const media = (page: number) => props.imageBase + "/" + previous[page - 1];
/** 最近一次预览的内容。继续编辑时不重建编辑器，以保留选区和撤销记录。 */
const preview = shallowRef<ReturnType<typeof read>>();
/** 预览只读取本地数据，点击保存时才将新图交给原公告接口。 */
function read() {
  if (!editor.value || preparing.value) throw Error("请等待图片读取完成。");
  if (!changed.value)
    return {
      body: props.value,
      legacy: props.legacy,
      keys: props.imageKeys ?? [],
      images: [] as MarkdownImageDraft[],
    };
  const { content, formats, images } = editor.value.read();
  if (!content.trim() && !images.length)
    return { body: "", legacy: false, keys: [], images: [] };
  const drafts: MarkdownImageDraft[] = [];
  const keys = images.map((image) => {
    if (image.page) return previous[image.page - 1];
    if (!image.dataUrl) throw Error("图片读取失败，请重新插入。");
    const id = crypto.randomUUID();
    drafts.push({ id, dataUrl: image.dataUrl });
    return id;
  });
  const body = encodeNotice(
    {
      content,
      formats,
      offsets: images.map((i) => i.offset),
      keys,
    },
    sourceMode,
  );
  if (body.length > 10000)
    throw Error(
      "公告正文连同排版和图片引用不能超过 10000 字符，请精简后重试。",
    );
  if (
    (formats.length || (keys.length && !sourceMode)) &&
    !decodeNotice(body, keys)
  )
    throw Error("正文存在暂不支持的格式，请清除格式后重新设置。");
  // 保留仍在旧版 Markdown 原文中使用的已授权配图。
  const retained =
    !keys.length && !formats.length
      ? previous.filter((id) => markdownImageKeys(body, true).has(id))
      : [];
  return {
    body,
    legacy: false,
    keys: [...new Set([...keys, ...retained])],
    images: drafts,
  };
}
function togglePreview() {
  issue.value = "";
  if (preview.value) {
    preview.value = undefined;
    return;
  }
  try {
    preview.value = read();
  } catch (error) {
    issue.value = (error as Error).message;
  }
}
defineExpose({ read });
</script>
<template>
  <section class="announcement-compose" aria-label="公告正文编辑">
    <header>
      <strong>正文</strong>
      <button
        type="button"
        class="secondary"
        :aria-pressed="!!preview"
        :disabled="disabled || preparing"
        @click="togglePreview"
      >
        <svg
          v-if="!preview"
          width="16"
          height="16"
          viewBox="0 0 24 24"
          aria-hidden="true"
          fill="none"
          stroke="currentColor"
          stroke-width="1.7"
        >
          <path d="M2 12Q12 -3 22 12Q12 27 2 12Z" />
          <circle cx="12" cy="12" r="3" />
        </svg>
        {{ preview ? "继续编辑" : "预览" }}
      </button>
    </header>
    <p v-if="sourceMode && !preview" class="muted">
      表格、代码或分隔线按 Markdown
      原文编辑。使用文字或段落样式后，原文标记将作为普通文字显示，请预览核对。
    </p>
    <DocumentText
      v-show="!preview"
      ref="editor"
      notice
      :content="initial?.content ?? value"
      :initial-markup="initialMarkup"
      :offsets="initial?.offsets ?? []"
      :formats="initial?.formats"
      :media="media"
      :previous-count="previous.length"
      :disabled="disabled"
      @change="
        changed = true;
        issue = '';
      "
      @preparing="preparing = $event"
    />
    <div v-if="preview" class="announcement-preview">
      <AnnouncementBody
        v-if="preview.body.trim()"
        :value="preview.body"
        :legacy="preview.legacy"
        :image-keys="preview.keys"
        :image-base="imageBase"
        :images="preview.images"
      />
      <p v-else class="muted">还没有内容可预览。</p>
    </div>
    <p v-if="issue" class="form-error" role="alert">{{ issue }}</p>
  </section>
</template>
<style scoped>
.announcement-compose {
  min-width: 0;
}
.announcement-compose header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 8px;
}
.announcement-compose header strong {
  font-size: 14px;
}
.announcement-compose header button {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-height: 34px;
  padding: 5px 14px;
  font-size: 13px;
}
.announcement-preview {
  min-height: 330px;
  max-height: 68vh;
  overflow: auto;
  border-radius: 10px;
  border: 1px solid var(--line);
  background: var(--surface);
  padding: 24px clamp(14px, 3vw, 48px);
}
</style>
