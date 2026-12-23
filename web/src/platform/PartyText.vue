<script setup lang="ts">
import { onMounted, ref } from "vue";
import Quill, { Delta, type Range } from "quill";
import { FontClass } from "quill/formats/font";
import { SizeStyle } from "quill/formats/size";
import "quill/dist/quill.core.css";
import { appearanceFonts } from "./appearance";
import { partyFile } from "./office";

/** 编辑和阅读共用排版组件。格式区间按编辑器索引计数，每幅插图占一位，文末有一个段落换行。 */
interface FormatRun {
  from: number;
  to: number;
  styles: Record<string, unknown>;
}
const props = defineProps<{
  content: string;
  offsets: number[];
  formats?: FormatRun[];
  media: (page: number) => string;
  readonly?: boolean;
}>();
const emit = defineEmits<{ change: [] }>();
const host = ref<HTMLElement>(),
  issue = ref(""),
  pending = ref(false),
  count = ref(0);
const style = ref<Record<string, unknown>>({});
// 正文只存稳定的字形标识，优先调用阅读设备的公文和企业字库，缺失时按相近字形回退。
const fonts = [
    ...appearanceFonts.slice(1),
    { id: "fz-title", name: "方正小标宋简体" },
    { id: "fangsong-gb", name: "仿宋 GB2312" },
    { id: "simhei", name: "黑体" },
    { id: "kaiti-gb", name: "楷体 GB2312" },
    { id: "times-new", name: "Times New Roman" },
    { id: "simsun", name: "宋体（阿拉伯数字）" },
    { id: "puhui", name: "阿里巴巴普惠体" },
  ],
  sizes = [
    "12px",
    "14px",
    "16px",
    "18px",
    "20px",
    "22px",
    "24px",
    "28px",
    "32px",
    "36px",
    "42px",
    "48px",
  ];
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
SizeStyle.whitelist = sizes;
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
    ],
    modules: {
      toolbar: false,
      history: { userOnly: true },
      uploader: { mimetypes: [] },
    },
  });
  editor.setContents(initial(), "silent");
  editor.history.clear();
  if (props.readonly) return;
  editor.root.setAttribute("role", "textbox");
  editor.root.setAttribute("aria-label", "正文");
  editor.root.setAttribute("aria-multiline", "true");
  editor.on("editor-change", () => {
    caret = editor.getSelection() ?? caret;
    sync();
  });
  editor.on("text-change", () => emit("change"));
  sync();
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
  else editor.removeFormat(caret.index, caret.length, "user");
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
  editor.disable();
  try {
    if (editor.root.querySelectorAll("img").length + files.length > 6)
      throw Error("每篇最多插入 6 张图片");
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
  const images: { offset: number; page?: number; data?: string }[] = [],
    formats: FormatRun[] = [];
  let content = "",
    index = 0;
  for (const op of editor.getContents().ops) {
    const from = index;
    if (typeof op.insert === "string") {
      content += op.insert;
      index += op.insert.length;
    } else {
      const src = op.insert?.image;
      const page =
        props.offsets.findIndex((_, i) => props.media(i + 1) === src) + 1;
      if (page) images.push({ offset: content.length, page });
      else if (
        typeof src === "string" &&
        /^data:image\/(png|jpeg);base64,/.test(src)
      )
        images.push({ offset: content.length, data: src.split(",")[1] });
      else throw Error("插图来源无效，请重新插入");
      index++;
    }
    if (op.attributes) formats.push({ from, to: index, styles: op.attributes });
  }
  return { content: content.slice(0, -1), images, formats };
}
defineExpose({ read });
</script>
<template>
  <div class="party-text" :class="{ reading: readonly }">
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
      <label class="insert-image" :aria-disabled="pending"
        >＋ 插入图片<input
          :disabled="pending"
          type="file"
          accept="image/png,image/jpeg"
          multiple
          @change="choose"
      /></label>
    </div>
    <div
      class="party-canvas"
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
          : "可粘贴或插入 6 张 JPG、PNG 图片，每张不超过 2 MB。")
      }}</span
      ><span :class="{ 'form-error': count > 20000 }">{{ count }} / 20000</span>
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
