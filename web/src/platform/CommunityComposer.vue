<script setup lang="ts">
import { ref, watch } from 'vue';
import CommunityEmojiPicker from './CommunityEmojiPicker.vue';
import CommunityTagPicker from './CommunityTagPicker.vue';
import { favoriteImages, favoriteImageSource } from './communityFavorites';
import Icon from '../preview/PlatformIcon.vue';
import { api, ApiError, profile } from './api';
import { channels, type ForumReceipt } from './community';

/** 发布成功后由父级刷新动态与话题统计。 */
const emit = defineEmits<{ published: [receipt: ForumReceipt] }>();
/** 当前草稿归属话题、展示身份与文字。 */
const category = ref(''), anonymous = ref(false), title = ref(''), body = ref('');
/** 发布分类和标签由作者明确选择，独立于当前浏览筛选。 */
const tags = ref<string[]>([]), categoryField = ref<HTMLSelectElement>(), tagPicker = ref<InstanceType<typeof CommunityTagPicker>>();
/** 投票入口打开时至少提供两个选项。 */
const voting = ref(false), options = ref(['', '']);
/** 表情选择及正文插入位置。 */
const picking = ref(false), editor = ref<HTMLTextAreaElement>(), emojiTrigger = ref<HTMLButtonElement>();
/** 已选原图仅留在内存，页面退出即释放。 */
const image = ref(''), imageName = ref(''), fileInput = ref<HTMLInputElement>();
/** 收藏图提交标识，服务端在过审前为帖子保存独立快照。 */
const favoriteImageId = ref('');
/** 员工在任何面板移除已选收藏后，清掉草稿中已经失效的引用。 */
watch(favoriteImages, images => {
  if (favoriteImageId.value && !images.some(item => item.id === favoriteImageId.value)) favoriteImageId.value = '';
});
/** 读取较大图片时阻止发布未完整的草稿。 */
const reading = ref(false), busy = ref(false), error = ref('');
/** 网络重试沿用上一次同内容的操作号。 */
let attempt: { json: string; id: string } | undefined;
watch(category, () => { tags.value = []; }, { flush: 'sync' });

/** 只读取员工选择的一张本地 JPEG/PNG，服务端会再次校验图片。 */
async function pickImage() {
  const file = fileInput.value?.files?.[0];
  if (!file || reading.value) return;
  fileInput.value!.value = '';
  error.value = '';
  if (!['image/jpeg', 'image/png'].includes(file.type) || file.size > 2 * 1024 * 1024) {
    error.value = '请选择 2 MB 以内的 JPG 或 PNG 图片。';
    return;
  }
  reading.value = true;
  try {
    const encoded = await new Promise<string>((resolve, reject) => {
      const reader = new FileReader();
      reader.onerror = () => reject(new Error('图片读取失败，请重新选择。'));
      reader.onload = () => resolve(String(reader.result));
      reader.readAsDataURL(file);
    });
    image.value = encoded;
    imageName.value = file.name;
    favoriteImageId.value = '';
  } catch (e) { error.value = (e as Error).message; }
  finally { reading.value = false; }
}
/** 以当前草稿提交；仅在服务器确认成功时重置。 */
async function submit() {
  if (busy.value || reading.value) return;
  error.value = '';
  if (!category.value) { error.value = '请选择发布分类。'; categoryField.value?.focus(); return; }
  if (!tags.value.length || tags.value.length > 3) { error.value = '请选择或添加 1–3 个标签。'; tagPicker.value?.focus(); return; }
  if (!body.value.trim() && !image.value && !favoriteImageId.value) {
    error.value = '请写下想分享的内容，或添加一张图片。'; editor.value?.focus(); return;
  }
  const choices = voting.value ? options.value.map(value => value.trim()) : [];
  if (voting.value && (choices.some(value => !value) || new Set(choices).size !== choices.length)) {
    error.value = '请输入完整且互不重复的投票选项。';
    return;
  }
  const json = JSON.stringify({
    channel: category.value, tags: tags.value, title: title.value.trim(), body: body.value.trim(), anonymous: anonymous.value,
    options: choices, ...(image.value ? { image: image.value } : {}), ...(favoriteImageId.value ? { favoriteImageId: favoriteImageId.value } : {}),
  });
  if (attempt?.json !== json) attempt = { json, id: crypto.randomUUID() };
  busy.value = true;
  try {
    const receipt = await api<ForumReceipt>('/community/posts', {
      method: 'POST', headers: { 'X-Operation-Id': attempt.id }, body: json,
    });
    title.value = ''; body.value = ''; image.value = ''; imageName.value = ''; favoriteImageId.value = '';
    voting.value = false; options.value = ['', '']; picking.value = false; attempt = undefined;
    category.value = ''; tags.value = []; emit('published', receipt);
  } catch (e) {
    error.value = e instanceof ApiError && e.code === 'COMMUNITY_TERM_BLOCKED'
      ? '动态包含敏感词，请检查标签、标题、正文和投票选项后重新提交。' : (e as Error).message;
  } finally { busy.value = false; }
}
</script>
<template>
  <form class="forum-card forum-composer" aria-label="发布社区动态" @submit.prevent="submit">
    <fieldset :disabled="busy || reading">
      <legend class="forum-sr">发布动态</legend>
      <div class="forum-composer-top">
        <div class="forum-segment" aria-label="发布身份">
          <button type="button" :aria-pressed="!anonymous" @click="anonymous = false"><Icon name="user" :size="16"/>实名发布</button>
          <button type="button" :aria-pressed="anonymous" @click="anonymous = true"><span aria-hidden="true">🎭</span>匿名马甲</button>
        </div>
        <span class="forum-byline">{{ anonymous ? '发布时分配新马甲' : profile?.user.name }}</span>
      </div>
      <input v-model="title" class="forum-title-input" aria-label="动态标题（选填）" maxlength="120" placeholder="标题（选填）" />
      <textarea ref="editor" v-model="body" class="forum-body-input" aria-label="动态正文" rows="3" maxlength="3000" placeholder="分享茶水间的新鲜事、工作中的发现，或向同事请教一个问题…" />
      <div v-if="image || favoriteImageId" class="forum-preview">
        <img :src="image || favoriteImageSource(favoriteImageId)" alt="待发布图片预览" />
        <div><strong>{{ favoriteImageId ? '收藏的图片表情' : imageName }}</strong><small>含图动态经审核后展示</small></div>
        <button type="button" class="forum-tool" aria-label="移除图片" @click="image = ''; imageName = ''; favoriteImageId = ''"><Icon name="close" :size="15"/></button>
      </div>
      <div v-if="voting" class="forum-poll-edit">
        <div class="forum-line"><strong>单选投票</strong><button class="forum-text" type="button" @click="voting = false">移除投票</button></div>
        <div v-for="(_, index) in options" :key="index" class="forum-option-edit">
          <span>{{ index + 1 }}</span>
          <input v-model="options[index]" :aria-label="'投票选项 ' + (index + 1)" :placeholder="'选项 ' + (index + 1)" maxlength="80" />
          <button v-if="options.length > 2" class="forum-tool" type="button" :aria-label="'移除选项 ' + (index + 1)" @click="options.splice(index, 1)"><Icon name="close" :size="15"/></button>
        </div>
        <button v-if="options.length < 6" type="button" class="forum-text" @click="options.push('')"><Icon name="plus" :size="14"/>添加选项</button>
      </div>
      <div class="forum-post-classification">
        <label class="forum-category-field"><strong>发布分类</strong>
          <select ref="categoryField" v-model="category" required aria-label="发布分类">
            <option value="" disabled>请选择分类</option>
            <option v-for="c in channels" :key="c.code" :value="c.code">{{ c.icon }} {{ c.name }}</option>
          </select>
        </label>
        <CommunityTagPicker v-if="category" :key="category" ref="tagPicker" v-model="tags" :channel="category"/>
      </div>
      <div class="forum-composer-footer">
        <div class="forum-inline">
          <button ref="emojiTrigger" type="button" class="forum-tool" :aria-expanded="picking" @click="picking = !picking">😊 表情</button>
          <input ref="fileInput" hidden type="file" accept="image/png,image/jpeg" @change="pickImage"/>
          <button type="button" class="forum-tool" @click="fileInput?.click()"><Icon name="upload" :size="15"/>图片</button>
          <button type="button" class="forum-tool" :aria-pressed="voting" @click="voting = !voting"><Icon name="chart" :size="15"/>投票</button>
        </div>
        <button type="submit" class="primary forum-publish">{{ busy ? '正在提交…' : '发布动态' }}<Icon name="arrow" :size="15"/></button>
      </div>
      <CommunityEmojiPicker v-if="picking" :editor="editor" :trigger="emojiTrigger" @close="picking = false"
        @image="id => { favoriteImageId = id; image = ''; imageName = '' }"/>
    </fieldset>
    <p v-if="error" role="alert" class="form-error">{{ error }}</p>
  </form>
</template>
