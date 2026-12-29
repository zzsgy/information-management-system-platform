<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import Icon from '../preview/PlatformIcon.vue';
import { profile } from './api';
import { communityEmoji } from './communityEmoji';
import CommunitySticker from './CommunitySticker.vue';
import CommunityAnimatedEmoji from './CommunityAnimatedEmoji.vue';
import { communityStickers } from './communityStickers';
import { emojiFavorites as favorites, favoriteImages, favoriteImageSource, favoritesReady as loaded,
  favoritesLoading as loading, favoritesSaving as saving, favoritesError as loadError,
  readFavorites as loadFavorites, writeFavorite } from './communityFavorites';

/** 两种编辑器共用选择器，目标文本框原生的选区及 maxlength 决定插入位置和字数上限。 */
const props = defineProps<{ editor?: HTMLTextAreaElement; trigger?: HTMLButtonElement }>();
/** 普通评论沿用原生文本框，富文本编辑器自行维护选区和格式。 */
const emit = defineEmits<{ close: []; image: [id: string]; symbol: [value: string] }>();
const view = ref<'all' | 'stickers' | 'favorites'>('all'), managing = ref(false);
/** 单次打开面板记住所选图包，收藏页仍展示本账号在所有图包中的收藏。 */
const themes = [{ id: 'linker', name: '灵狮' }, { id: 'sprouts', name: '萌芽' }] as const;
const pack = ref<(typeof themes)[number]['id']>('linker');
/** 选择与读取本地图片的状态仅属于当前编辑面板。 */
const error = ref(''), status = ref(''), reading = ref(false);
const fileInput = ref<HTMLInputElement>();
/** 同一张图片遇到不确定的网络错误时重复选取仍沿用本次编号。 */
let uploadAttempt: { data: string; id: string } | undefined;
/** 账号收藏同时包含 Unicode 表情和原创贴纸，仅在各自对应的网格中显示。 */
const symbols = computed(() => view.value === 'all' ? Object.keys(communityEmoji)
  : view.value === 'favorites' ? favorites.value.filter(symbol => Object.hasOwn(communityEmoji, symbol)) : []);
const stickers = computed(() => view.value === 'stickers' ? communityStickers.filter(sticker => (sticker.pack === 'sprouts') === (pack.value === 'sprouts'))
  : view.value === 'favorites' ? communityStickers.filter(sticker => favorites.value.includes(sticker.token)) : []);
const firstTab = ref<HTMLButtonElement>();

onMounted(() => { firstTab.value?.focus({ preventScroll: true }); void loadFavorites(); });

/** 返回触发按钮，关闭后键盘使用者可接着操作工具栏。 */
function close() {
  emit('close');
  props.trigger?.focus({ preventScroll: true });
}

/** 用服务器确认结果更新星标；重复收藏、取消均按同一账号的目标状态落库。 */
async function toggleFavorite(symbol: string) {
  if (saving.value || !loaded.value) return;
  status.value = ''; error.value = '';
  const remove = favorites.value.includes(symbol);
  if (await writeFavorite('/' + encodeURIComponent(symbol), remove ? 'DELETE' : 'PUT')) {
    const name = communityEmoji[symbol] ?? communityStickers.find(sticker => sticker.token === symbol)?.label;
    status.value = (remove ? '已取消收藏' : '已收藏') + '「' + name + '」';
  }
}

/** 上传一张本地图片到本人收藏夹；接收方重新校验格式、大小并移除元数据。 */
async function uploadImage() {
  const file = fileInput.value?.files?.[0];
  if (!file || reading.value || saving.value) return;
  fileInput.value!.value = ''; error.value = ''; status.value = '';
  if (!['image/png', 'image/jpeg'].includes(file.type) || file.size > 2 * 1024 * 1024) {
    error.value = '请选择 2 MB 以内的 PNG 或 JPG 图片。'; return;
  }
  const owner = profile.value?.user.id;
  reading.value = true;
  try {
    const data = await new Promise<string>((resolve, reject) => {
      const reader = new FileReader();
      reader.onload = () => resolve(String(reader.result));
      reader.onerror = () => reject(new Error('图片读取失败，请重新选择。'));
      reader.readAsDataURL(file);
    });
    if (!owner || owner !== profile.value?.user.id) return;
    if (uploadAttempt?.data !== data) uploadAttempt = { data, id: crypto.randomUUID() };
    if (await writeFavorite('/images/' + uploadAttempt.id, 'PUT', data)) {
      uploadAttempt = undefined; status.value = '已收藏图片表情';
    }
  } catch (failure) { error.value = (failure as Error).message; }
  finally { reading.value = false; }
}

/** 管理时移除个人图片；正常点选只将它加入当前草稿。 */
async function chooseImage(id: string) {
  status.value = ''; error.value = '';
  if (managing.value) {
    if (await writeFavorite('/images/' + encodeURIComponent(id), 'DELETE')) status.value = '已移除图片表情';
  } else {
    emit('image', id); emit('close'); props.editor?.focus({ preventScroll: true });
  }
}

/** 选择时替换当前选区并触发编辑器原有的 v-model，保留光标及草稿。 */
function choose(symbol: string) {
  error.value = '';
  if (managing.value) { void toggleFavorite(symbol); return; }
  const field = props.editor;
  if (!field) { emit('symbol', symbol); emit('close'); return; }
  if (field.matches(':disabled')) return;
  if (field.value.length - field.selectionEnd + field.selectionStart + symbol.length > field.maxLength) {
    error.value = '字数已达上限，请缩短正文后再插入表情。'; return;
  }
  field.setRangeText(symbol, field.selectionStart, field.selectionEnd, 'end');
  field.dispatchEvent(new Event('input', { bubbles: true }));
  emit('close'); field.focus({ preventScroll: true });
}
</script>
<template>
  <section class="forum-emoji-panel" aria-label="表情选择器" @keydown.esc.stop.prevent="close">
    <div class="picker-head">
      <div class="picker-views" role="group" aria-label="表情来源">
        <button ref="firstTab" type="button" :aria-pressed="view === 'all'" @click="view = 'all'">常用表情</button>
        <button type="button" :aria-pressed="view === 'stickers'" @click="view = 'stickers'">社区贴纸</button>
        <button type="button" :aria-pressed="view === 'favorites'" @click="view = 'favorites'">我的收藏</button>
      </div>
      <button type="button" class="picker-close" aria-label="关闭表情面板" @click="close"><Icon name="close" :size="15"/></button>
    </div>
    <div class="picker-toolbar">
      <span>{{ managing ? '点选表情可收藏或取消' : '点选使用表情' }}</span>
      <button type="button" :disabled="!loaded || saving" :aria-pressed="managing" @click="managing = !managing; status = ''; error = ''">
        <Icon name="star" :size="13"/>{{ managing ? '完成管理' : '管理收藏' }}
      </button>
    </div>
    <div v-if="symbols.length" class="picker-grid">
      <button v-for="symbol in symbols" :key="symbol" type="button" class="picker-cell"
        :title="communityEmoji[symbol] || symbol" :disabled="managing && saving"
        :aria-pressed="managing ? favorites.includes(symbol) : undefined"
        :aria-label="(managing ? (favorites.includes(symbol) ? '取消收藏' : '收藏') : '插入') + (communityEmoji[symbol] || symbol)"
        @click="choose(symbol)">
        <CommunityAnimatedEmoji :symbol="symbol"/><small v-if="favorites.includes(symbol)" aria-hidden="true">★</small>
      </button>
    </div>
    <div v-if="view === 'stickers'" class="picker-packs" role="group" aria-label="贴纸分组">
      <button v-for="group in themes" :key="group.id" type="button" :aria-pressed="pack === group.id"
        @click="pack = group.id">{{ group.name }}</button>
    </div>
    <div v-if="stickers.length" class="picker-stickers"
      :class="{ 'lion-pack': view === 'stickers' && pack !== 'sprouts', 'favorite-stickers': view === 'favorites' }">
      <button v-for="sticker in stickers" :key="sticker.token" type="button" class="picker-cell" :disabled="managing && saving"
        :aria-pressed="managing ? favorites.includes(sticker.token) : undefined"
        :aria-label="(managing ? (favorites.includes(sticker.token) ? '取消收藏贴纸' : '收藏贴纸') : '插入贴纸') + sticker.label"
        @click="choose(sticker.token)">
        <CommunitySticker :sticker="sticker"/><small v-if="favorites.includes(sticker.token)" aria-hidden="true">★</small>
      </button>
    </div>
    <template v-if="view === 'favorites'">
      <div class="picker-toolbar">
        <strong>图片表情</strong>
        <input ref="fileInput" type="file" hidden accept="image/png,image/jpeg" @change="uploadImage"/>
        <button class="picker-upload" type="button" :disabled="reading || saving || !loaded" @click="fileInput?.click()">
          <Icon name="upload" :size="14"/>{{ reading || saving ? '处理中…' : '上传图片表情' }}
        </button>
      </div>
      <div v-if="favoriteImages.length" class="picker-images">
        <button v-for="(picture, index) in favoriteImages" :key="picture.id" type="button" :disabled="saving || reading"
          :aria-label="(managing ? '移除' : '使用') + '图片表情 ' + (index + 1)" @click="chooseImage(picture.id)">
          <img :src="favoriteImageSource(picture.id)" alt="" loading="lazy"/>
          <span v-if="managing" aria-hidden="true">×</span>
        </button>
      </div>
      <p v-if="loading && !loaded" role="status">正在读取收藏…</p>
      <p v-else-if="loaded && !favoriteImages.length && !favorites.length">还没有收藏。可上传图片，或收藏喜欢的表情和贴纸。</p>
    </template>
    <p v-if="loadError" class="form-error" role="alert">{{ loadError }} <button class="forum-text" type="button" @click="loadFavorites">重新读取</button></p>
    <p v-if="error" class="form-error" role="alert">{{ error }}</p>
    <span class="forum-sr" role="status">{{ status }}</span>
  </section>
</template>
<style scoped>
.forum-emoji-panel { box-sizing: border-box; width: min(100%, 344px); min-width: 0; margin-block-start: 8px; padding: 10px; border: 1px solid var(--line); border-radius: 10px; background: var(--surface); color: var(--ink); }
.picker-head, .picker-toolbar, .picker-views, .picker-toolbar button { display: flex; align-items: center; gap: 5px; }
.picker-head, .picker-toolbar { justify-content: space-between; flex-wrap: wrap; }
.picker-head { display: grid; grid-template-columns: minmax(0, 1fr) auto; }
.forum-emoji-panel button { border: 0; border-radius: 6px; background: transparent; color: inherit; font: inherit; cursor: pointer; }
.forum-emoji-panel button:focus-visible { outline: 2px solid var(--brand); outline-offset: 1px; }
.forum-emoji-panel button:hover { background: var(--brand-soft); }
.forum-emoji-panel button:disabled { opacity: .55; cursor: default; }
.picker-views { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 1px; padding: 3px; border-radius: 8px; background: var(--surface-muted); }
.picker-views button { min-width: 0; padding: 4px 2px; font-size: 13px; white-space: nowrap; }
.picker-views button[aria-pressed=true] { color: var(--brand); background: var(--surface); font-weight: 650; }
.picker-close { padding: 5px; display: grid; place-items: center; }
.picker-toolbar { margin-block: 8px 5px; color: var(--text-secondary); font-size: 12px; }
.picker-toolbar button { padding: 3px 5px; color: var(--brand); }
.picker-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(min(34px, 100%), 1fr)); gap: 3px; }
.picker-grid .picker-cell { position: relative; padding: 4px; min-height: 34px; font-size: 20px; line-height: 1; }
.picker-cell[aria-pressed=true] { background: var(--brand-soft); }
.picker-packs { display: flex; gap: 8px; margin-block: 6px 8px; border-bottom: 1px solid var(--line); }
.picker-packs button { min-width: 4em; }
.picker-packs button { padding: 5px 1px; border-bottom: 2px solid transparent; border-radius: 4px 4px 0 0; font-size: 12px; color: var(--text-secondary); }
.picker-packs button[aria-pressed=true] { color: var(--brand); border-bottom-color: var(--brand); font-weight: 650; }
.picker-stickers { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 6px; }
.picker-stickers.lion-pack { grid-template-columns: repeat(3, minmax(0, 1fr)); max-height: min(18rem, 42vh); overflow-y: auto; padding: 2px; }
.favorite-stickers { max-height: min(16rem, 40vh); overflow-y: auto; padding: 2px; }
.picker-stickers .picker-cell { display: grid; place-items: center; position: relative; padding: 4px; }
.picker-stickers .community-sticker { width: 100%; }
.lion-pack .community-sticker { max-width: 4.5rem; }
.picker-cell small { position: absolute; right: 1px; top: 1px; color: var(--brand); font: 10px/1 sans-serif; }
.picker-images { display: grid; grid-template-columns: repeat(auto-fill, minmax(48px, 1fr)); gap: 5px; max-height: 200px; overflow: auto; }
.picker-images button { position: relative; display: grid; place-items: center; padding: 4px; aspect-ratio: 1; background: var(--surface-muted); }
.picker-images img { max-width: 100%; width: 100%; height: 100%; object-fit: contain; }
.picker-images span { position: absolute; inset: 0 0 auto auto; padding-inline: 4px; border-radius: 4px; color: var(--danger); background: var(--surface); }
.forum-emoji-panel p { margin: 8px 0 2px; font-size: 13px; }
</style>
