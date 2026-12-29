<script setup lang="ts">
import { onMounted, onBeforeUnmount, ref } from "vue";
import Quill, { Delta, Parchment, type Range } from "quill";
import { FontClass } from "quill/formats/font";
import { SizeStyle } from "quill/formats/size";
import "quill/dist/quill.core.css";
import { partyFile } from "./office";
import { ArticleSymbol, withArticleSymbols } from "./articleSymbols";

import {
  chineseSizes,
  documentFonts as fonts,
  documentSizes as sizes,
  noticeSizes,
  paragraphTools,
  type FormatRun,
} from "./announcementFormat";

/** 编辑和阅读共用排版组件，公告单独启用段落工具。 */
const props = defineProps<{
  content: string;
  offsets: number[];
  formats?: FormatRun[];
  media: (page: number) => string;
  readonly?: boolean;
  /** 公告沿用既有图片数量和正文限制，取消编辑区 Tab 快捷键。 */
  notice?: boolean;
  /** 技术文库使用相同排版工具，保留自己的图片、字数和表情规则。 */
  article?: boolean;
  /** 从旧版公告导入，仅接收本站 Markdown 或旧富文本渲染器的安全结果。 */
  initialMarkup?: string;
  /** 旧公告转换前的已授权图片数，原图按编号匹配。 */
  previousCount?: number;
  disabled?: boolean;
}>();
const emit = defineEmits<{ change: []; preparing: [busy: boolean] }>();
const pictureLimit = props.article ? 100 : props.notice ? 3 : 6;
const textLimit = props.article ? 500000 : props.notice ? 10000 : 20000;
if (props.article) Quill.register(ArticleSymbol, true);
/** 仅控制公告输入时的自动编号。手工插入的编号列表仍可通过工具栏增减层级。 */
const autoNumbering = ref(true);
const host = ref<HTMLElement>(),
  issue = ref(""),
  pending = ref(false),
  count = ref(0);
const style = ref<Record<string, unknown>>({});
const toggles = [
  ["bold", "加粗", "B"],
  ["italic", "斜体", "I"],
  ["underline", "下划线", "U"],
  ["strike", "删除线", "S"],
];
const aligns = [
  ["", "左对齐"],
  ["center", "居中"],
  ["right", "右对齐"],
  ["justify", "两端对齐"],
];
FontClass.whitelist = fonts.map((f) => f.id);
SizeStyle.whitelist = noticeSizes;
// 仅在公告编辑器的 formats 中启用，其他文档的段落能力保持不变。
if (props.notice) {
  for (const tool of paragraphTools)
    Quill.register(
      new Parchment.StyleAttributor(tool.key, tool.css, {
        scope: Parchment.Scope.BLOCK,
        whitelist: tool.values,
      }),
      true,
    );
}
Quill.register(SizeStyle, true);
let editor: Quill;
let caret: Range = { index: 0, length: 0 };
/** 旧正文不含格式，按原有 UTF-16 偏移重放图片。读取时只使用本站受控图片地址。 */
function initial() {
  const base = new Delta();
  let last = 0;
  props.offsets.forEach((pos, i) => {
    base
      .insert(props.content.slice(last, pos))
      .insert({ image: props.media(i + 1) });
    last = pos;
  });
  base.insert(props.content.slice(last) + "\n");
  let index = 0;
  const marks = new Delta();
  for (const run of props.formats ?? []) {
    marks.retain(run.from - index).retain(run.to - run.from, run.styles);
    index = run.to;
  }
  return base.compose(marks);
}
function sync() {
  style.value = editor.getFormat(caret);
  count.value = editor.getText().length - 1;
}
onMounted(() => {
  editor = new Quill(host.value!, {
    readOnly: props.readonly,
    placeholder: props.readonly ? "" : "输入正文，或在光标处粘贴图片…",
    formats: [
      "font",
      "size",
      "header",
      "bold",
      "italic",
      "underline",
      "strike",
      "align",
      "list",
      "color",
      "background",
      "indent",
      "blockquote",
      "script",
      "image",
      ...(props.article ? ["articleSymbol"] : []),
      ...(props.notice ? ["link", ...paragraphTools.map((t) => t.key)] : []),
    ],
    modules: {
      toolbar: false,
      history: { userOnly: true },
      uploader: { mimetypes: [] },
    },
  });
  // 不拦截原生 Tab / Shift+Tab 焦点导航，包括列表和行首。
  if (props.notice) delete editor.keyboard.bindings.Tab;
  const start = props.initialMarkup
    ? editor.clipboard.convert({ html: props.initialMarkup })
    : initial();
  editor.setContents(
    props.article ? withArticleSymbols(start) : start,
    "silent",
  );
  editor.history.clear();
  if (props.readonly) return;
  editor.root.setAttribute("role", "textbox");
  editor.root.setAttribute("aria-label", "正文");
  editor.root.setAttribute("aria-multiline", "true");
  editor.on("editor-change", () => {
    caret = editor.getSelection() ?? caret;
    sync();
  });
  editor.on("text-change", () => {
    if (props.notice) issue.value = "";
    emit("change");
  });
  sync();
});
onBeforeUnmount(() => {
  if (props.article && editor) editor.scroll.detach();
});
/** 工具栏焦点切换后恢复原选区，确保字号、颜色、对齐作用于当前段落或文字。 */
function format(name: string, value: unknown) {
  if (!editor.hasFocus()) {
    const selection = caret;
    editor.focus({ preventScroll: true });
    editor.setSelection(selection, "silent");
  }
  editor.format(name, value || false, "user");
  sync();
}
function select(e: Event) {
  return (e.target as HTMLSelectElement).value;
}
function command(action: string) {
  editor.focus({ preventScroll: true });
  if (action === "undo") editor.history.undo();
  else if (action === "redo") editor.history.redo();
  else if (props.notice) {
    // Quill 的整段清除会删除选区中的嵌入对象。只取消选中文字和段落上的格式，原图保留。
    const range = editor.getSelection() ?? caret;
    const inline = [
      "bold",
      "italic",
      "underline",
      "strike",
      "color",
      "background",
      "size",
      "font",
      "script",
      "link",
    ];
    const block = [
      "header",
      "align",
      "list",
      "indent",
      "blockquote",
      ...paragraphTools.map((tool) => tool.key),
    ];
    const reset = (names: string[]) =>
      Object.fromEntries(names.map((k) => [k, false]));
    editor.history.cutoff();
    if (range.length)
      editor.formatText(range.index, range.length, reset(inline), "user");
    else for (const key of inline) editor.format(key, false, "user");
    editor.formatLine(range.index, range.length, reset(block), "user");
    editor.setSelection(range, "silent");
    editor.history.cutoff();
  } else editor.removeFormat(caret.index, caret.length, "user");
}
/** 关闭自动编号时空格按普通文字处理，回车开始普通段落。Tab 始终交给浏览器。 */
function numberKey(event: KeyboardEvent) {
  if (
    !props.notice ||
    autoNumbering.value ||
    props.readonly ||
    event.isComposing ||
    event.shiftKey ||
    event.metaKey ||
    event.ctrlKey ||
    event.altKey
  )
    return;
  if (event.key === " ") {
    event.stopPropagation();
    return;
  }
  if (event.key !== "Enter") return;
  const range = editor.getSelection();
  if (!range || range.length || editor.getFormat(range).list !== "ordered")
    return;
  event.preventDefault();
  event.stopPropagation();
  const [line] = editor.getLine(range.index);
  if (!line) return;
  const advance = line.length() > 1;
  if (advance)
    editor.insertText(range.index, "\n", { list: "ordered" }, "user");
  const at = range.index + (advance ? 1 : 0);
  editor.formatLine(at, 0, { list: false, indent: false }, "user");
  editor.setSelection(at, 0, "silent");
}
function clean(value: unknown) {
  return typeof value === "string" ? value : "";
}
/** 等待图片解码时锁住当前选区。服务端保存原图编号或新图片数据，不保存网页地址。 */
async function insert(files: File[]) {
  if (!files.length || pending.value || props.readonly) return;
  issue.value = "";
  // 浏览器的 selectionchange 可能晚于粘贴事件，优先读取实际光标。
  const { index, length } = editor.getSelection() ?? caret;
  pending.value = true;
  emit("preparing", true);
  editor.disable();
  try {
    const removed = editor
      .getContents(index, length)
      .ops.filter((op) => typeof op.insert === "object").length;
    if (
      editor.root.querySelectorAll("img").length - removed + files.length >
      pictureLimit
    )
      throw Error("每篇最多插入 " + pictureLimit + " 张图片");
    const change = new Delta().retain(index).delete(length);
    for (const file of files) {
      if (!["image/png", "image/jpeg"].includes(file.type))
        throw Error("请选择 JPG 或 PNG 图片");
      change.insert({
        image: "data:" + file.type + ";base64," + (await partyFile(file, 2)),
      });
    }
    editor.enable();
    editor.updateContents(change, "user");
    editor.setSelection(index + files.length, 0, "silent");
  } catch (e) {
    issue.value = (e as Error).message;
  } finally {
    editor.enable();
    pending.value = false;
    emit("preparing", false);
  }
}
function choose(e: Event) {
  const input = e.target as HTMLInputElement;
  void insert(Array.from(input.files ?? []));
  input.value = "";
}
/** 优先处理剪贴板图片。外部网页仅接收纯文本，避免外链和未授权的媒体进入正文。 */
function paste(e: ClipboardEvent) {
  if (props.readonly || pending.value) return;
  const files = Array.from(e.clipboardData?.files ?? []).filter((f) =>
    f.type.startsWith("image/"),
  );
  if (files.length) {
    void insert(files);
    return;
  }
  const text = e.clipboardData?.getData("text/plain");
  if (!text) return;
  const { index, length } = editor.getSelection() ?? caret;
  const value = text.replace(/\r\n?/g, "\n");
  editor.updateContents(
    new Delta().retain(index).delete(length).insert(value),
    "user",
  );
  editor.setSelection(index + value.length, 0, "silent");
}
/** 按光标顺序分离纯文本、样式区间和插图，便于全文检索和保留旧附件。 */
function read() {
  if (pending.value) throw Error("图片读取中，请稍候");
  const images: {
      offset: number;
      page?: number;
      data?: string;
      dataUrl?: string;
    }[] = [],
    formats: FormatRun[] = [];
  let content = "",
    index = 0;
  for (const op of editor.getContents().ops) {
    const from = index;
    if (typeof op.insert === "string") {
      content += op.insert;
      index += op.insert.length;
    } else if (props.article && typeof op.insert?.articleSymbol === "string") {
      content += op.insert.articleSymbol;
      index += op.insert.articleSymbol.length;
    } else {
      const src = op.insert?.image;
      const page =
        Array.from(
          { length: props.previousCount ?? props.offsets.length },
          (_, i) => props.media(i + 1),
        ).findIndex((url) => url === src) + 1;
      if (page) images.push({ offset: content.length, page });
      else if (
        typeof src === "string" &&
        /^data:image\/(png|jpeg);base64,/.test(src)
      )
        images.push({
          offset: content.length,
          ...(props.notice ? { dataUrl: src } : { data: src.split(",")[1] }),
        });
      else throw Error("插图来源无效，请重新插入");
      index++;
    }
    // 图片编号及来源独立处理，不把替代文本、宽高等图片属性当成正文样式。
    if (op.attributes && (!props.notice || typeof op.insert === "string"))
      formats.push({ from, to: index, styles: op.attributes });
  }
  return { content: content.slice(0, -1), images, formats };
}
/** 弹出表情面板会移动焦点，选择后在原选区替换，插入的符号可整体删除。 */
function insertSymbol(value: string) {
  if (!props.article || props.readonly || pending.value || props.disabled)
    return;
  const { index, length } = caret;
  editor.updateContents(
    new Delta().retain(index).delete(length).insert({ articleSymbol: value }),
    "user",
  );
  editor.setSelection(index + 1, 0, "user");
}
defineExpose({ read, insert, insertSymbol });
</script>
<template>
  <div
    class="party-text"
    :class="{ reading: readonly, 'notice-text': notice }"
    :inert="disabled || undefined"
  >
    <div
      v-if="!readonly"
      class="rich-tools"
      role="toolbar"
      aria-label="正文格式"
    >
      <div class="group">
        <button
          type="button"
          aria-label="撤销"
          title="撤销"
          @mousedown.prevent
          @click="command('undo')"
        >
          ↶
        </button>
        <button
          type="button"
          aria-label="重做"
          title="重做"
          @mousedown.prevent
          @click="command('redo')"
        >
          ↷
        </button>
      </div>
      <div class="group">
        <select
          aria-label="段落样式"
          :value="style.header || ''"
          @change="format('header', Number(select($event)))"
        >
          <option value="">正文</option>
          <option v-for="n in 4" :key="n" :value="n">
            {{ ["一级", "二级", "三级", "四级"][n - 1] }}标题
          </option>
        </select>
        <select
          aria-label="字体"
          :value="clean(style.font)"
          @change="format('font', select($event))"
        >
          <option value="">默认字体</option>
          <option v-for="f in fonts" :key="f.id" :value="f.id">
            {{ f.name }}
          </option>
        </select>
        <select
          aria-label="字号"
          :value="clean(style.size)"
          @change="format('size', select($event))"
        >
          <option value="">字号</option>
          <template v-if="notice">
            <option
              v-for="[name, pt] in chineseSizes"
              :key="name"
              :value="pt + 'pt'"
            >
              {{ name }} · {{ pt }} 磅
            </option>
          </template>
          <option v-for="s in sizes" :key="s" :value="s">{{ s }}</option>
        </select>
      </div>
      <div class="group">
        <button
          type="button"
          v-for="[key, label, icon] in toggles"
          :key="key"
          :class="key"
          :aria-label="label"
          :title="label"
          :aria-pressed="!!style[key]"
          @mousedown.prevent
          @click="format(key, !style[key])"
        >
          {{ icon }}
        </button>
        <label
          v-for="[key, label] in [
            ['color', '文字颜色'],
            ['background', '文字底色'],
          ]"
          :key="key"
          :title="label"
          class="ink"
          :style="{
            '--ink':
              clean(style[key]) || (key === 'color' ? '#c03a39' : '#ffdb7b'),
          }"
          >{{ key === "color" ? "A" : "▰"
          }}<input
            type="color"
            :aria-label="label"
            :value="
              clean(style[key]) || (key === 'color' ? '#c03a39' : '#ffdb7b')
            "
            @input="format(key, select($event))"
        /></label>
      </div>
      <div class="group" v-if="notice">
        <button
          type="button"
          v-for="[value, name, icon] in [
            ['super', '上标', 'x²'],
            ['sub', '下标', 'x₂'],
          ]"
          :key="value"
          :aria-label="name"
          :title="name"
          :aria-pressed="style.script === value"
          @mousedown.prevent
          @click="format('script', style.script === value ? false : value)"
        >
          {{ icon }}
        </button>
      </div>
      <button
        v-if="notice"
        type="button"
        class="auto-number"
        :aria-pressed="autoNumbering"
        aria-label="自动编号"
        title="输入编号时自动创建列表，回车续号"
        @mousedown.prevent
        @click="autoNumbering = !autoNumbering"
      >
        <span aria-hidden="true">{{ autoNumbering ? "✓" : "" }}</span
        >自动编号
      </button>
      <div class="insert-tools">
        <label class="insert-image" :aria-disabled="pending"
          >＋ 插入图片<input
            :disabled="pending"
            type="file"
            accept="image/png,image/jpeg"
            multiple
            @change="choose"
        /></label>
        <slot name="extras" />
      </div>
      <div v-if="notice" class="tool-divider" />
      <div class="group">
        <button
          type="button"
          v-for="[key, label] in aligns"
          :key="key"
          :title="label"
          :aria-label="label"
          :aria-pressed="clean(style.align) === key"
          @mousedown.prevent
          @click="format('align', key)"
        >
          <svg
            width="17"
            height="17"
            viewBox="0 0 18 18"
            stroke="currentColor"
            stroke-width="1.6"
            aria-hidden="true"
          >
            <path d="M1 3H17M1 11H17" />
            <path
              :d="
                key === 'center'
                  ? 'M4 7H14M4 15H14'
                  : key === 'right'
                    ? 'M7 7H17M7 15H17'
                    : key === 'justify'
                      ? 'M1 7H17M1 15H17'
                      : 'M1 7H11M1 15H11'
              "
            />
          </svg>
        </button>
      </div>
      <div class="group">
        <button
          type="button"
          v-for="[key, label, icon] in [
            ['bullet', '项目列表', '• ☰'],
            ['ordered', '编号列表', '1. ☰'],
          ]"
          :key="key"
          :title="label"
          :aria-label="label"
          :aria-pressed="style.list === key"
          @mousedown.prevent
          @click="format('list', style.list === key ? false : key)"
        >
          {{ icon }}
        </button>
        <template v-if="notice">
          <button
            v-for="[change, name] in [
              ['-1', '减少缩进'],
              ['+1', '增加缩进'],
            ]"
            :key="change"
            type="button"
            :title="name"
            :aria-label="name"
            @mousedown.prevent
            @click="format('indent', change)"
          >
            <svg
              width="17"
              height="17"
              viewBox="0 0 18 18"
              stroke="currentColor"
              stroke-width="1.5"
              fill="none"
              aria-hidden="true"
            >
              <path d="M1 3H17M8 7H17M8 11H17M1 15H17" />
              <path :d="change === '-1' ? 'M5 6L2 9L5 12' : 'M2 6L5 9L2 12'" />
            </svg>
          </button>
        </template>
        <button
          type="button"
          title="清除格式"
          aria-label="清除格式"
          @mousedown.prevent
          @click="command('clear')"
        >
          Tₓ
        </button>
      </div>
      <div class="paragraph-settings" v-if="notice">
        <div
          class="paragraph-control"
          v-for="tool in paragraphTools"
          :key="tool.key"
        >
          <span>{{ tool.label }}</span>
          <select
            :aria-label="tool.label"
            :value="clean(style[tool.key])"
            @change="format(tool.key, select($event))"
          >
            <option value="">默认</option>
            <option v-for="v in tool.values" :key="v" :value="v">
              {{
                v.endsWith("em")
                  ? v.replace("em", " 字符")
                  : v.endsWith("pt")
                    ? v.replace("pt", " 磅")
                    : v + " 倍"
              }}
            </option>
          </select>
        </div>
      </div>
    </div>
    <slot v-if="!readonly" name="accessory" />
    <div
      class="party-canvas"
      @keydown.capture="numberKey"
      @paste.capture.stop.prevent="paste"
      @drop.capture.stop.prevent
    >
      <div ref="host"></div>
    </div>
    <div v-if="!readonly" class="rich-foot">
      <span :class="{ 'form-error': !!issue }">{{
        issue ||
        (pending
          ? "正在插入图片…"
          : "可粘贴或插入 " +
            pictureLimit +
            " 张 JPG、PNG 图片，每张不超过 2 MB。")
      }}</span
      ><span :class="{ 'form-error': count > textLimit }">{{
        notice
          ? `${count} 字 · 含格式上限 ${textLimit} 字符`
          : `${count} / ${textLimit}`
      }}</span>
    </div>
  </div>
</template>
<style scoped>
.party-text {
  min-width: 0;
  overflow-wrap: anywhere;
}
.party-text:not(.reading) {
  border: 1px solid var(--line);
  border-radius: 10px;
  background: var(--surface);
}
.party-text:not(.reading):focus-within {
  border-color: var(--brand);
}
.rich-tools,
.group,
.rich-foot,
.rich-tools button,
.rich-tools label {
  display: flex;
  align-items: center;
}
.rich-tools {
  flex-wrap: wrap;
  gap: 6px 9px;
  padding: 10px;
  border-radius: 10px 10px 0 0;
  background: var(--surface-muted);
  border-bottom: 1px solid var(--line);
}
.group {
  flex-wrap: wrap;
  gap: 2px;
}
.group + .group {
  border-left: 1px solid var(--line);
  padding-left: 8px;
}
.rich-tools select,
.rich-tools button,
.rich-tools label {
  width: auto;
  min-width: 30px;
  min-height: 32px;
  height: 32px;
  margin: 0;
  padding: 0 6px;
  justify-content: center;
  cursor: pointer;
  border: 0;
  border-radius: 6px;
  background: transparent;
  color: inherit;
  font-size: 14px;
  line-height: 1.2;
  box-shadow: none;
}
.rich-tools select {
  font-size: 13px;
}
.rich-tools button:where(:hover, [aria-pressed="true"]),
.rich-tools select:hover,
.rich-tools label:hover {
  background: var(--brand-soft);
  color: var(--brand);
}
.rich-tools .bold {
  font-weight: 800;
}
.rich-tools .italic {
  font-style: italic;
  font-family: Georgia, serif;
}
.rich-tools .strike {
  text-decoration: line-through;
}
.rich-tools .underline {
  text-decoration: underline;
}
.rich-tools label {
  position: relative;
  overflow: hidden;
}
.rich-tools .ink {
  font-weight: 700;
}
.ink:after {
  position: absolute;
  content: "";
  bottom: 3px;
  width: 18px;
  height: 3px;
  background: var(--ink);
}
.insert-tools {
  display: flex;
  gap: 5px;
  align-items: center;
}
.party-text:not(.notice-text) .insert-tools {
  order: 1;
}
.rich-tools .insert-image {
  font-size: 13px;
  color: var(--brand);
  font-weight: 600;
  background: var(--surface);
  padding: 0 10px;
  border: 1px solid var(--line);
}
.rich-tools input {
  position: absolute;
  opacity: 0;
  inset: 0;
  width: 100%;
  height: 100%;
  cursor: pointer;
}
.rich-tools label:focus-within {
  outline: 2px solid var(--brand);
}
.rich-foot {
  border-top: 1px solid var(--line);
  padding: 9px 16px;
  justify-content: space-between;
  gap: 8px;
  color: var(--text-secondary);
  font-size: 12px;
}
.rich-foot span:last-child {
  white-space: nowrap;
}
.notice-text .rich-foot {
  flex-wrap: wrap;
}
.party-canvas :deep(.ql-container) {
  font: inherit;
  color: inherit;
}
.party-canvas :deep(.ql-editor) {
  font-size: 16px;
  line-height: 1.9;
  padding: 24px clamp(14px, 3vw, 48px);
  min-height: clamp(320px, 46vh, 780px);
  max-height: 66vh;
  overflow-wrap: anywhere;
  tab-size: 4;
}
.party-canvas :deep(.ql-editor.ql-blank:before) {
  left: clamp(14px, 3vw, 48px);
  font-style: normal;
  color: var(--text-secondary);
}
.reading :deep(.ql-editor) {
  padding: 0;
  min-height: 0;
  max-height: none;
  overflow: visible;
}
.party-canvas :deep(.ql-editor img) {
  max-width: 100%;
  height: auto;
  max-height: 85vh;
  object-fit: contain;
  vertical-align: middle;
}
.party-canvas :deep(.ql-font-fz-title) {
  font-family:
    "方正小标宋简体", "FZXiaoBiaoSong-B05S", "宋体", SimSun,
    "IMS Noto Serif SC", serif;
}
.party-canvas :deep(.ql-font-fangsong-gb) {
  font-family:
    "仿宋_GB2312", FangSong_GB2312, "仿宋", FangSong, "IMS Noto Serif SC", serif;
}
.party-canvas :deep(.ql-font-simhei) {
  font-family: "黑体", SimHei, "IMS Noto Sans SC", sans-serif;
}
.party-canvas :deep(.ql-font-kaiti-gb) {
  font-family:
    "楷体_GB2312", KaiTi_GB2312, "楷体", KaiTi, "IMS LXGW WenKai", serif;
}
.party-canvas :deep(.ql-font-times-new) {
  font-family: "Times New Roman", Times, "IMS Noto Serif SC", serif;
}
.party-canvas :deep(.ql-font-simsun) {
  font-family: "宋体", SimSun, "IMS Noto Serif SC", serif;
}
.party-canvas :deep(.ql-font-puhui) {
  font-family:
    "阿里巴巴普惠体", "Alibaba PuHuiTi", "阿里巴巴普惠体 3.0",
    "Alibaba PuHuiTi 3.0", "阿里巴巴普惠体 2.0", "Alibaba PuHuiTi 2.0",
    "IMS Noto Sans SC", sans-serif;
}
.party-canvas :deep(.ql-font-noto-sans) {
  font-family: "IMS Noto Sans SC", sans-serif;
}
.party-canvas :deep(.ql-font-noto-serif) {
  font-family: "IMS Noto Serif SC", serif;
}
.party-canvas :deep(.ql-font-wenkai) {
  font-family: "IMS LXGW WenKai", serif;
}
.party-canvas :deep(.ql-editor :is(h1, h2, h3, h4)) {
  font-weight: 700;
  line-height: 1.55;
  margin: 0.4em 0;
  letter-spacing: normal;
  color: inherit;
}
.party-canvas :deep(.ql-editor h1) {
  font-size: 2em;
}
.party-canvas :deep(.ql-editor h2) {
  font-size: 1.65em;
}
.party-canvas :deep(.ql-editor h3) {
  font-size: 1.4em;
}
.party-canvas :deep(.ql-editor h4) {
  font-size: 1.2em;
}
.notice-text .tool-divider {
  width: 100%;
  height: 1px;
  background: var(--line);
}
.notice-text .rich-tools {
  gap: 8px 5px;
  padding: 10px 14px;
  container-type: inline-size;
}
.notice-text .rich-tools :is(button, select, label) {
  margin: 0;
  flex-shrink: 0;
  white-space: nowrap;
}
.notice-text .group {
  gap: 3px;
}
.notice-text .group select {
  background: var(--surface);
  border: 1px solid var(--line);
}
.notice-text .group select[aria-label="字体"] {
  width: 134px;
}
.notice-text .group select[aria-label="字号"] {
  width: 105px;
}
.notice-text .rich-tools button {
  font-size: 15px;
}
.notice-text .rich-tools button[aria-pressed="true"] {
  background: var(--brand-soft);
  color: var(--brand);
  box-shadow: inset 0 0 0 1px color-mix(in srgb, var(--brand) 26%, transparent);
}
.notice-text .rich-tools .paragraph-settings {
  display: flex;
  flex-wrap: wrap;
  flex: 1 1 514px;
  justify-content: space-between;
  gap: 6px 10px;
  padding-left: 10px;
  border-left: 1px solid var(--line);
}
.notice-text .paragraph-control {
  display: flex;
  flex-direction: row;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  padding: 0;
  font-weight: 500;
  overflow: visible;
}
.notice-text .paragraph-control > span {
  white-space: nowrap;
}
.notice-text .paragraph-settings select {
  width: 80px;
  background: var(--surface);
  border: 1px solid var(--line);
  min-width: 80px;
}
.notice-text .rich-tools .auto-number {
  margin-left: auto;
  font-size: 13px;
  gap: 5px;
}
.auto-number span {
  display: grid;
  place-items: center;
  border-radius: 4px;
  width: 14px;
  height: 14px;
  border: 1px solid var(--line);
  font-size: 11px;
}
.notice-text .rich-tools .auto-number[aria-pressed="true"] {
  color: var(--ink);
  background: transparent;
  box-shadow: none;
}
.auto-number[aria-pressed="true"] span {
  color: var(--surface);
  border-color: var(--brand);
  background: var(--brand);
}
.notice-text .party-canvas :deep(.ql-editor) {
  font-size: 17px;
  line-height: 1.85;
  display: flex;
  flex-direction: column;
  cursor: text;
}
.notice-text.reading .party-canvas :deep(.ql-editor) {
  cursor: auto;
}
.notice-text .party-canvas :deep(.ql-editor > *) {
  flex: none;
}
.notice-text .party-canvas :deep(.ql-editor > p) {
  margin-block: 0 0.55em;
}
/* 在文库目录旁收拢工具间距，让插图和表情仍可并排，第二行保留全部段落设置。 */
@container (min-width: 836px) and (max-width: 965px) {
  .notice-text .rich-tools .group :is(button, label) {
    min-width: 24px;
    padding-inline: 4px;
  }
  .notice-text .rich-tools .group {
    gap: 2px;
  }
  .notice-text .group select[aria-label="字体"] {
    width: 124px;
  }
  .notice-text .group select[aria-label="字号"] {
    width: 101px;
  }
  .notice-text .rich-tools .auto-number,
  .notice-text .rich-tools .insert-image {
    padding-inline: 5px;
  }
  .notice-text .rich-tools .paragraph-settings {
    flex-basis: 510px;
    gap: 5px;
  }
}
@container (max-width: 835px) {
  .notice-text .rich-tools .paragraph-settings {
    flex-basis: 100%;
    padding-left: 0;
    border-left: none;
    display: grid;
    grid-template-columns: repeat(
      auto-fit,
      minmax(min(100%, 150px), max-content)
    );
    justify-content: start;
    gap: 8px 16px;
  }
  .notice-text .paragraph-control {
    justify-content: space-between;
  }
}
@container (max-width: 652px) {
  .notice-text .rich-tools .group + .group {
    border: 0;
    padding: 0;
  }
  .notice-text .rich-tools .group:has(select) {
    order: -1;
    width: 100%;
    display: grid;
    grid-template-columns: 0.9fr 1.2fr 1fr;
    gap: 5px;
  }
  .notice-text .rich-tools .group select[aria-label] {
    width: 100%;
    min-width: 0;
    padding: 0 3px;
  }
  .notice-text .rich-tools .paragraph-settings {
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 6px 10px;
  }
  .notice-text .rich-tools .paragraph-settings select {
    min-width: 0;
    flex: 1;
    width: 0;
  }
  .notice-text .paragraph-control {
    gap: 4px;
  }
  .notice-text .rich-tools .group {
    gap: 1px;
  }
  .notice-text .rich-tools .group :is(button, label) {
    min-width: 26px;
    padding-inline: 3px;
  }
  .notice-text .rich-tools .auto-number,
  .notice-text .rich-tools .insert-image {
    padding-inline: 4px;
  }
}
@media (max-width: 680px) {
  .rich-tools {
    gap: 4px;
  }
  .group + .group {
    border: 0;
    padding: 0;
  }
  .rich-tools select {
    padding: 0 2px;
  }
  .rich-tools button,
  .rich-tools label {
    min-width: 28px;
  }
}
</style>
