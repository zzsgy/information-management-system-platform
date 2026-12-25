<script setup lang="ts">
import Icon from "../preview/PlatformIcon.vue";
import CommunityMessageBody from "./CommunityMessageBody.vue";
import { computed, ref, watch } from "vue";
import { api } from "./api";
import { portalTime } from "./portal";
import type { ForumPost } from "./community";

/** 旧投票和新版投票共用一张选票；结果和本人是否已投均取服务端值。 */
const props = defineProps<{ post: ForumPost }>();
const emit = defineEmits<{ updated: [post: ForumPost] }>();
const chosen = ref<string[]>([]),
  suggestion = ref(""),
  busy = ref(false),
  error = ref("");
const voted = computed(() => props.post.options.some((o) => o.selected));
const locked = computed(
  () => busy.value || props.post.closed || props.post.status !== "PUBLISHED",
);
watch(
  () => props.post.id,
  () => {
    chosen.value = [];
    suggestion.value = "";
    error.value = "";
  },
);
function pick(id: string) {
  if (props.post.maxChoices === 1) chosen.value = [id];
  else
    chosen.value = chosen.value.includes(id)
      ? chosen.value.filter((x) => x !== id)
      : [...chosen.value, id];
}
/** 每次操作后按同一标识刷新票数，即使有其他人同时投票也以实际计数为准。 */
async function send(add: boolean) {
  if (locked.value) return;
  busy.value = true;
  error.value = "";
  try {
    await api(
      "/community/polls/" + props.post.id + (add ? "/options" : "/ballot"),
      {
        method: add ? "POST" : "PUT",
        body: JSON.stringify(
          add
            ? { label: suggestion.value.trim() }
            : { optionIds: chosen.value },
        ),
      },
    );
    emit("updated", await api<ForumPost>("/community/posts/" + props.post.id));
    if (add) suggestion.value = "";
    else chosen.value = [];
  } catch (e) {
    error.value = (e as Error).message;
  } finally {
    busy.value = false;
  }
}
</script>
<template>
  <section class="forum-poll" aria-label="投票选项">
    <div class="forum-line ballot-summary">
      <div class="ballot-rule">
        <strong>{{
          post.maxChoices === 1
            ? "单选投票"
            : "最多选 " + post.maxChoices + " 项"
        }}</strong>
        <small>{{ post.voters }} 人参与</small>
      </div>
      <!-- 截止状态沿用服务端结果，结束后仍保留准确的北京时间。 -->
      <div
        class="ballot-deadline"
        :class="{ timed: post.closesAt && !post.closed, closed: post.closed }"
      >
        <span>
          <Icon name="clock" :size="17" />
          {{ post.closed ? "已截止" : post.closesAt ? "截止时间" : "长期开放" }}
        </span>
        <time v-if="post.closesAt" :datetime="post.closesAt" title="北京时间">{{
          portalTime(post.closesAt)
        }}</time>
      </div>
    </div>
    <button
      v-for="o in post.options"
      :key="o.id"
      type="button"
      class="forum-ballot"
      :class="{ chosen: o.selected || chosen.includes(o.id) }"
      :disabled="
        locked ||
        voted ||
        (!chosen.includes(o.id) &&
          post.maxChoices !== 1 &&
          chosen.length >= (post.maxChoices || 1))
      "
      :aria-pressed="o.selected || chosen.includes(o.id)"
      @click="pick(o.id)"
    >
      <span><CommunityMessageBody compact :body="o.label" /></span
      ><small
        >{{ o.selected ? "已投 · " : chosen.includes(o.id) ? "已选 · " : ""
        }}{{ o.votes }} 票{{
          post.voters
            ? " · " + Math.round((o.votes * 100) / post.voters) + "%"
            : ""
        }}</small
      >
    </button>
    <p v-if="!post.options.length" class="forum-muted">
      暂无选项，可以添加第一个候选项。
    </p>
    <form
      v-if="post.allowOptions && !post.closed && post.status === 'PUBLISHED'"
      class="hub-inline"
      @submit.prevent="send(true)"
    >
      <input
        v-model="suggestion"
        aria-label="补充选项"
        placeholder="补充一个候选项"
        maxlength="80"
        required
      />
      <button class="secondary" :disabled="busy || !suggestion.trim()">
        添加选项
      </button>
    </form>
    <button
      v-if="!voted && !post.closed && post.status === 'PUBLISHED'"
      type="button"
      class="primary ballot-submit"
      :disabled="busy || !chosen.length"
      @click="send(false)"
    >
      确认投票
    </button>
    <p v-if="error" role="alert" class="form-error">{{ error }}</p>
  </section>
</template>
