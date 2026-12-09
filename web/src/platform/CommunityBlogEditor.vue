<script setup lang="ts">
import { nextTick, ref, watch } from "vue";
import { api } from "./api";
import { CommunityBlogBody, blogColors } from "./blogMarkdown";
import { markdownImageKeys, markdownImageUploads, type MarkdownImageDraft } from "./markdownImages";
import { favoriteImageSource } from "./communityFavorites";
import CommunityEmojiPicker from "./CommunityEmojiPicker.vue";

/** 跨设备草稿用同一标识和版本保存，失败时保留编辑器中的内容。 */
const props = defineProps<{ id: string; existing: boolean }>();
const emit = defineEmits<{ done: []; cancel: [] }>();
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
const draftBase = () => '/api/v1/community/blogs/' + props.id + '/draft/images';

/** 替换当前选区并恢复焦点，保留被格式化的文字便于连续使用工具栏。 */
async function replace(start: number, end: number, value: string, selection = value.length, length = 0) {
  if (body.value.length - (end - start) + value.length > 50000) { error.value = '正文最多 50000 字。'; return; }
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
  return [...markdownImageKeys(value)].filter((key): key is string => key !== undefined);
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
    if (kept.length + files.length > 6) throw new Error('每篇博客最多支持 6 张图片。');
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
    if (body.value.length - end + start + block.length > 50000) throw new Error('正文长度不足以插入这些图片。');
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
      title.value = "";
      body.value = "";
      version.value = 0;
      ready.value = true;
      return;
    }
    try {
      const item = await api<Draft>("/community/blogs/" + id + "/draft");
      if (active) {
        title.value = item.title;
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
    const item = await api<Draft>("/community/blogs/" + props.id + "/draft", {
      method: "PUT",
      body: JSON.stringify({
        title: title.value,
        body: body.value,
        version: version.value,
        publish,
        imageKeys: blogImageKeys(body.value),
        images: markdownImageUploads(body.value, images.value),
      }),
    });
    version.value = item.version;
    images.value = [];
    if (publish) emit("done");
    else notice.value = "草稿已保存到你的账号。";
  } catch (e) {
    error.value = (e as Error).message;
  } finally {
    busy.value = false;
  }
}
</script>
<template>
  <form class="forum-card hub-editor" @submit.prevent="save(true)">
    <h2>{{ existing ? "修订文章" : "写博客" }}</h2>
    <fieldset :disabled="busy || preparing || !ready">
      <label
        >文章标题<input
          v-model="title"
          maxlength="120"
          placeholder="给教程、论文解读或实践笔记起个标题"
      /></label>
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
          maxlength="50000"
          rows="15"
          placeholder="写下正文，可使用上方工具排版，或直接粘贴图片。每篇最多 6 张 PNG、JPEG，每张不超过 2 MB。"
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
