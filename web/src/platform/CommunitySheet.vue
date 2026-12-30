<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from "vue";
import { api, ApiError } from "./api";
import { type ForumPost } from "./community";
import { portalTime } from "./portal";
import { visibilityNames, type SheetData, type Answers } from "./pollSheet";
import { pollHash } from "./pollLink";
import Icon from "../preview/PlatformIcon.vue";
import SheetForm from "./SheetForm.vue";
import SheetReport from "./SheetReport.vue";
/** 列表仅加载摘要，进入分享链接才取题目和本人答卷。每次切换投票按帖子标识重新挂载。 */
const props = defineProps<{ post: ForumPost; detail?: boolean }>();
const emit = defineEmits<{ updated: [post: ForumPost] }>();
const data = ref<SheetData>(),
  busy = ref(false),
  error = ref(""),
  report = ref(false),
  notice = ref(""),
  wall = ref(false);
const base = "/community/polls/" + props.post.id;
const survey = props.post.formKind === "SURVEY";
const closed = computed(() => data.value?.closed ?? props.post.closed);
const pending = computed(
  () =>
    data.value?.pending ??
    (!!props.post.startsAt && Date.parse(props.post.startsAt) > Date.now()),
);
/** 刷新时只在有结果权限的情况下保留统计视图。下架后不保留已加载的数据。 */
async function load(initial = false, automatic = false) {
  if (busy.value) return;
  busy.value = true;
  error.value = "";
  try {
    data.value = await api<SheetData>(base + "/sheet", {}, !automatic);
    report.value =
      !!data.value.counts &&
      (initial ? !!data.value.mine || data.value.closed : report.value);
    if (!report.value) wall.value = false;
  } catch (e) {
    error.value = (e as Error).message;
    wall.value = false;
    // 访问权限失效时清空详情；临时网络故障仍保留在填答案。
    if (e instanceof ApiError && [401, 403, 404].includes(e.status))
      data.value = undefined;
  } finally {
    busy.value = false;
  }
}
/** 正式提交和补项均回读服务器状态；网络重试沿用当前整份回答。 */
async function send(
  payload:
    | { answers: Answers }
    | { question: string; label: string; confidential: boolean },
) {
  if (busy.value) return;
  busy.value = true;
  error.value = notice.value = "";
  const vote = "answers" in payload;
  try {
    await api(base + (vote ? "/ballot" : "/options"), {
      method: vote ? "PUT" : "POST",
      body: JSON.stringify(payload),
    });
    notice.value = vote
      ? "已成功提交，感谢参与。"
      : "候选项已添加，请选择后提交。";
    busy.value = false;
    await load(vote);
    emit("updated", await api<ForumPost>("/community/posts/" + props.post.id));
  } catch (e) {
    error.value = (e as Error).message;
  } finally {
    busy.value = false;
  }
}
/** 投票墙只在页面可见时刷新，退出即停止。 */
let timer: number | undefined;
onMounted(() => {
  if (!props.detail) return;
  void load(true);
  timer = window.setInterval(() => {
    if (document.hidden || !data.value) return;
    const now = Date.now();
    const starting =
      data.value.pending &&
      props.post.startsAt &&
      Date.parse(props.post.startsAt) <= now;
    const closing =
      !data.value.closed &&
      props.post.closesAt &&
      Date.parse(props.post.closesAt) <= now;
    if (wall.value || starting || closing) void load(false, true);
  }, 10000);
});
onUnmounted(() => clearInterval(timer));
</script>
<template>
  <div
    class="sheet-stack"
    :class="{ 'sheet-wall': wall }"
    @keydown.esc="wall = false"
  >
    <div class="sheet-between sheet-overview">
      <div class="sheet-row">
        <strong v-if="wall">{{ post.title }}</strong
        ><b v-else>{{ post.questionCount }} 道题</b>
        <small>{{ data?.voters ?? post.voters }} 人参与</small>
        <span v-if="pending && post.startsAt" class="sheet-badge"
          >{{ portalTime(post.startsAt) }} 开始</span
        >
      </div>
      <div
        class="ballot-deadline"
        :class="{ timed: post.closesAt && !closed, closed }"
      >
        <span
          ><Icon name="clock" :size="17" />{{
            closed ? "已截止" : post.closesAt ? "截止时间" : "长期开放"
          }}</span
        >
        <time v-if="post.closesAt" :datetime="post.closesAt" title="北京时间">{{
          portalTime(post.closesAt)
        }}</time>
      </div>
      <a v-if="!detail" class="primary sheet-link" :href="pollHash(post.id)"
        >{{
          closed || pending ? "查看详情" : survey ? "填写问卷" : "参与投票"
        }}
        →</a
      >
    </div>
    <template v-if="detail">
      <template v-if="data">
        <div class="sheet-between">
          <div v-if="!wall" class="sheet-row">
            <button
              type="button"
              class="sheet-tab"
              :aria-pressed="!report"
              @click="report = false"
            >
              {{ data.mine ? "我的答卷" : survey ? "问卷填写" : "投票选题" }}
            </button>
            <button
              v-if="data.counts"
              type="button"
              class="sheet-tab"
              :aria-pressed="report"
              @click="report = true"
            >
              逐题统计
            </button>
          </div>
          <small v-else>每 10 秒自动更新</small>
          <div class="sheet-row">
            <small>{{ visibilityNames[data.sheet.visibility] }}</small
            ><button class="forum-text" :disabled="busy" @click="load()">
              刷新
            </button>
            <button v-if="report" class="secondary" @click="wall = !wall">
              {{ wall ? "退出投票墙" : "投票墙" }}
            </button>
          </div>
        </div>
        <p v-if="notice && !wall" class="sheet-note" role="status">
          {{ notice }}
        </p>
        <SheetForm
          v-show="!report"
          :data="data"
          :busy="busy"
          @submit="(answers) => send({ answers })"
          @suggest="
            (question, label, confidential) =>
              send({ question, label, confidential })
          "
        />
        <SheetReport
          v-if="report && data.counts"
          :id="post.id"
          :data="data"
          :wall="wall"
        />
      </template>
      <p v-else-if="busy">正在加载题目…</p>
      <p v-if="error" role="alert" class="form-error">
        {{ error }} <button class="forum-text" @click="load()">重新读取</button>
      </p>
    </template>
  </div>
</template>
