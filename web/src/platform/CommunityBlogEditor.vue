<script setup lang="ts">
import { nextTick, ref, watch } from "vue";
import { api } from "./api";
import { CommunityBlogBody, blogColors } from "./blogMarkdown";
import { markdownImageKeys, type MarkdownImageDraft } from "./markdownImages";
import { favoriteImageSource } from "./communityFavorites";
import CommunityEmojiPicker from "./CommunityEmojiPicker.vue";

/** 跨设备草稿用同一标识和版本保存，失败时保留编辑器中的内容。 */
const props = defineProps<{ id: string; existing: boolean; importMode?: boolean; topics?: string[] }>();
const emit = defineEmits<{ done: []; cancel: []; draftSaved:[id:string] }>();
const topic = ref("综合技术");
const title = ref(""),
  body = ref(""),
  version = ref(0),
  preview = ref(false),
  error = ref(""),
  notice = ref(""),
  busy = ref(false),
  ready = ref(false);
/** 浏览器中的新图随草稿一次提交；已保存的图片按文章权限读取。 */
const images = ref<MarkdownImageDraft[]>([]), preparing = ref(false), picking = ref(false);
const editor = ref<HTMLTextAreaElement>(), trigger = ref<HTMLButtonElement>(), chooser = ref<HTMLInputElement>();
const draftBase = () => '/api/v1/technical-library/articles/' + props.id + '/draft/images';

/** 替换当前选区并恢复焦点，保留被格式化的文字便于连续使用工具栏。 */
async function replace(start: number, end: number, value: string, selection = value.length, length = 0) {
  if (body.value.length - (end - start) + value.length > 500000) { error.value = '正文最多 500000 字。'; return; }
  body.value = body.value.slice(0, start) + value + body.value.slice(end);
  await nextTick();
  editor.value?.focus();
  editor.value?.setSelectionRange(start + selection, start + selection + length);
}
/** 标题、引用和列表作用于所在行，文字样式作用于选区。 */
function format(type: string) {
  const field = editor.value;
  if (!field || !type) return;
  let start = field.selectionStart;
  const end = field.selectionEnd;
  const prefixes: Record<string, string> = { h2: '## ', h3: '### ', quote: '> ', list: '- ' };
  if (type in prefixes) {
    start = body.value.slice(0, start).lastIndexOf('\n') + 1;
    const value = body.value.slice(start, end).split('\n').map(line => prefixes[type] +
      (type === 'h2' || type === 'h3' ? line.replace(/^#{1,6}\s+/, '') : line)).join('\n');
    void replace(start, end, value);
    return;
  }
  const color = Object.hasOwn(blogColors, type);
  const open = color ? '[' : type === 'bold' ? '**' : '*';
  const close = color ? '](color:' + type + ')' : open;
  const selected = body.value.slice(start, end) || '文字';
  void replace(start, end, open + selected + close, open.length, selected.length);
}
function applyMenuFormat(event: Event) {
  const menu = event.target as HTMLSelectElement;
  format(menu.value);
  menu.value = '';
}
/** 旧文中的外部图片仍显示替代文字，只有平台内联图需要提交给图片存储。 */
function blogImageKeys(value: string): string[] {
  return [...markdownImageKeys(value, false, true)].filter((key): key is string => key !== undefined);
}
/** 同步上传、剪贴板和自己收藏的图片都走相同的类型、大小和数量检查。 */
async function insertImages(files: File[], fromFavorite?: string) {
  const field = editor.value;
  if (!field || preparing.value || busy.value || (!files.length && !fromFavorite)) return;
  const start = field.selectionStart, end = field.selectionEnd;
  preparing.value = true;
  error.value = '';
  try {
    if (fromFavorite) {
      const response = await fetch(favoriteImageSource(fromFavorite), { credentials: 'same-origin', cache: 'no-store' });
      if (!response.ok) throw new Error('未能读取收藏图片，请重新选择。');
      const blob = await response.blob();
      files = [new File([blob], '收藏表情', {type: blob.type})];
    }
    const kept = blogImageKeys(body.value.slice(0,start) + body.value.slice(end));
    if (kept.length + files.length > 100) throw new Error('每篇文章最多支持 100 张图片。');
    if (files.some(file => !['image/png','image/jpeg'].includes(file.type) || file.size > 2 * 1024 * 1024))
      throw new Error('请选择 2 MB 以内的 PNG 或 JPEG 图片。');
    const added = await Promise.all(files.map(file => new Promise<MarkdownImageDraft>((resolve,reject) => {
      const reader = new FileReader();
      reader.onload = () => resolve({id: crypto.randomUUID(), dataUrl: String(reader.result)});
      reader.onerror = () => reject(new Error('图片读取失败，请重新选择。'));
      reader.readAsDataURL(file);
    })));
    const block = '\n\n' + added.map((image,index) => '![' + (fromFavorite ? '收藏表情' : '图片 ' + (kept.length + index + 1)) +
      '](inline-image/' + image.id + ')').join('\n\n') + '\n\n';
    if (body.value.length - end + start + block.length > 500000) throw new Error('正文长度不足以插入这些图片。');
    images.value = [...images.value.filter(item => kept.includes(item.id)), ...added];
    await replace(start,end,block);
  } catch (failure) { error.value = (failure as Error).message; }
  finally { preparing.value = false; await nextTick(); field.focus(); }
}
function paste(event: ClipboardEvent) {
  const files = Array.from(event.clipboardData?.files ?? []).filter(file => file.type.startsWith('image/'));
  if (files.length) { event.preventDefault(); void insertImages(files); }
}
function chooseFiles(event: Event) {
  const input = event.target as HTMLInputElement, files = Array.from(input.files ?? []);
  input.value = '';
  void insertImages(files);
}
interface Draft {
  title: string;
  topic: string;
  body: string;
  version: number;
}
watch(
  () => props.id,
  async (id, _, cleanup) => {
    let active = true;
    cleanup(() => {
      active = false;
    });
    ready.value = false;
    images.value = []; picking.value = false; preview.value = false;
    error.value = "";
    notice.value = "";
    if (!props.existing) {
      topic.value = "综合技术";
      title.value = "";
      body.value = "";
      version.value = 0;
      ready.value = true;
      return;
    }
    try {
      const item = await api<Draft>("/technical-library/articles/" + id + "/draft");
      if (active) {
        title.value = item.title;
        topic.value = item.topic;
        body.value = item.body;
        version.value = item.version;
        ready.value = true;
      }
    } catch (e) {
      if (active) error.value = (e as Error).message;
    }
  },
  { immediate: true },
);
/** 文件和图片全部解析成功后才填入新草稿，失败可重新选择。 */
const folderFiles=ref<File[]>([]), documentChoices=ref<File[]>([]);
async function readFiles(event: Event) {
  const input=event.target as HTMLInputElement;
  const files=Array.from(input.files ?? []);
  input.value="";
  if (!files.length) return;
  const {articleFiles}=await import("./technicalArticleImport");
  folderFiles.value=files;
  documentChoices.value=articleFiles(files);
  error.value="";
  if (!documentChoices.value.length) {error.value="请选择一份 Markdown、Word、Excel 或 PDF 文档。";return;}
  if (documentChoices.value.length===1) await importChoice(documentChoices.value[0]!);
}
function chooseDocument(event:Event) {
  const select=event.target as HTMLSelectElement;
  const file=documentChoices.value[select.selectedIndex-1];
  select.value="";
  if(file) void importChoice(file);
}
async function importChoice(file:File) {
  preparing.value=true; error.value="";
  try {
    const {importTechnicalArticle}=await import("./technicalArticleImport");
    const content=await importTechnicalArticle(file,folderFiles.value);
    folderFiles.value=[];documentChoices.value=[];
    body.value=content.body; title.value=content.title; images.value=content.images;
    preview.value=true;
  } catch (e) {error.value=(e as Error).message;}
  finally {preparing.value=false;}
}
async function save(publish: boolean) {
  if (busy.value || preparing.value || !ready.value) return;
  if (!title.value.trim() || (publish && !body.value.trim())) {
    error.value = "请填写标题，提交审核时还需填写正文。";
    return;
  }
  busy.value = true;
  error.value = "";
  notice.value = "";
  try {
    const references=markdownImageKeys(body.value,false,true);
    if(publish && references.has(undefined)) throw new Error("正文有未导入的配图。请使用「插入图片」替换外部地址，或从本地同时导入文章和配图。");
    const keys=new Set([...references].filter((key):key is string=>key!==undefined));
    const item = await api<Draft>("/technical-library/articles/" + props.id + "/draft", {
      method: "PUT",
      body: JSON.stringify({
        title: title.value,
        topic:topic.value.trim() || "综合技术",
        body: body.value,
        version: version.value,
        publish,
        imageKeys: [...keys],
        images: images.value.filter(item=>keys.has(item.id)).map(item=>({id:item.id,data:item.dataUrl.split(",")[1]})),
      }),
    });
    version.value = item.version;
    images.value = [];
    if (publish) emit("done");
    else { emit("draftSaved", props.id); notice.value = "草稿已保存到你的账号。"; }
  } catch (e) {
    error.value = (e as Error).message;
  } finally {
    busy.value = false;
  }
}
</script>
<template>
  <form class="forum-card hub-editor" @submit.prevent="save(true)">
    <h2>{{ existing || version ? "修订文章" : importMode ? "导入技术文章" : "写技术文章" }}</h2>
    <div v-if="importMode && !body && !version" class="article-file-picker">
      <label>选择文档和配图<input type="file" multiple :disabled="preparing" accept=".md,.markdown,.docx,.xls,.xlsx,.pdf,image/*" @change="readFiles" /></label>
      <label>选择含配图的文章文件夹<input type="file" webkitdirectory multiple :disabled="preparing" @change="readFiles" /></label>
      <label v-if="documentChoices.length>1">选择要导入的文章
        <select :disabled="preparing" @change="chooseDocument">
          <option value="">请选择文档</option><option v-for="(file,i) in documentChoices" :key="i" :value="i">{{file.webkitRelativePath || file.name}}</option>
        </select>
      </label>
      <small>支持 Markdown、Word（.docx）、Excel 和 PDF，每份最大 16 MB。Markdown 引用本地图片时，请同时选择配图或文章文件夹。</small>
    </div>
    <p v-if="preparing" role="status">正在处理文件和配图…</p>
    <fieldset :disabled="busy || preparing || !ready">
      <label
        >文章标题<input
          v-model="title"
          maxlength="120"
          placeholder="给教程、论文解读或实践笔记起个标题"
      /></label>
      <label>专题<input v-model="topic" list="technical-topics" maxlength="60" placeholder="选择或输入专题名称" /></label>
      <datalist id="technical-topics"><option v-for="item in topics" :key="item" :value="item" /></datalist>
      <div class="hub-inline">
        <strong>Markdown 正文</strong
        ><button
          type="button"
          class="forum-tool"
          :aria-pressed="preview"
          @click="preview = !preview"
        >
          {{ preview ? "继续编辑" : "预览排版" }}
        </button>
      </div>
      <div v-if="!preview" class="blog-tools" role="toolbar" aria-label="正文格式和插入">
        <button type="button" class="forum-tool" @click="format('bold')"><b>加粗</b></button>
        <button type="button" class="forum-tool" @click="format('italic')"><i>斜体</i></button>
        <select aria-label="段落格式" @change="applyMenuFormat"><option value="">段落格式</option>
          <option value="h2">二级标题</option><option value="h3">三级标题</option>
          <option value="list">项目列表</option><option value="quote">引用</option>
        </select>
        <select aria-label="文字颜色" @change="applyMenuFormat"><option value="">文字颜色</option>
          <option v-for="(name,key) in blogColors" :key="key" :value="key">{{ name }}</option>
        </select>
        <button type="button" class="forum-tool" @click="chooser?.click()">插入图片</button>
        <input ref="chooser" type="file" accept="image/png,image/jpeg" multiple hidden @change="chooseFiles" />
        <button ref="trigger" type="button" class="forum-tool" :aria-expanded="picking" @click="picking = !picking">😊 表情</button>
      </div>
      <CommunityEmojiPicker v-if="picking && !preview" :editor="editor" :trigger="trigger" @close="picking=false" @image="id => insertImages([], id)"/>
      <label v-if="!preview">
        <textarea
          ref="editor"
          v-model="body"
          @paste="paste"
          aria-label="Markdown 正文"
          maxlength="500000"
          rows="15"
          placeholder="写下正文，可使用上方工具排版，或直接粘贴图片。支持 PNG、JPEG，每张不超过 2 MB。"
        />
      </label>
      <div v-else class="hub-preview">
        <CommunityBlogBody v-if="body" :value="body" :images="images" :image-base="draftBase()" />
        <p v-else>填写正文后可以预览排版。</p>
      </div>
      <small
        >以本人姓名发表。提交后经社区管理员审核公开；已发布文章重新送审期间会暂时退出公开列表。</small
      >
      <div class="hub-actions">
        <button type="button" class="secondary" @click="save(false)">
          保存草稿</button
        ><button class="primary">提交审核</button>
      </div>
    </fieldset>
    <p v-if="notice" role="status">{{ notice }}</p>
    <p v-if="error" role="alert" class="form-error">{{ error }}</p>
    <button
      type="button"
      class="forum-text"
      :disabled="busy"
      @click="emit('cancel')"
    >
      返回文章列表
    </button>
  </form>
</template>
