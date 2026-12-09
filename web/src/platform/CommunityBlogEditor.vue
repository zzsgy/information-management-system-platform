<script setup lang="ts">
import { ref, watch } from "vue";
import { api } from "./api";
import MarkdownImageView from "./MarkdownImageView.vue";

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
  if (busy.value || !ready.value) return;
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
      }),
    });
    version.value = item.version;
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
    <fieldset :disabled="busy || !ready">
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
      <label v-if="!preview">
        <textarea
          v-model="body"
          aria-label="Markdown 正文"
          maxlength="50000"
          rows="15"
          placeholder="用 ## 写小标题，用列表说明步骤，也可以插入代码块、表格和参考文献链接。"
        />
      </label>
      <div v-else class="hub-preview">
        <MarkdownImageView v-if="body" :value="body" />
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
