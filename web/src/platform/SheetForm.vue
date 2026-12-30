<script setup lang="ts">
import { computed, nextTick, reactive, ref, watch } from "vue";
import {
  type Answers,
  type Question,
  type SheetData,
  choice,
  scopeNames,
  issue,
  questionTypes,
  shuffled,
  submission,
  visibleQuestions,
} from "./pollSheet";
import SheetDirectory from "./SheetDirectory.vue";
import CommunityMessageBody from "./CommunityMessageBody.vue";
/** 预览与真实答题使用相同的分支、排序和数量校验，预览不发送请求。 */
const props = defineProps<{
  data: SheetData;
  busy?: boolean;
  preview?: boolean;
}>();
const emit = defineEmits<{
  submit: [answers: Answers];
  suggest: [id: string, label: string, confidential: boolean];
}>();
/** 已提交时只回显当前账号的选票。发布者不具备代填能力。 */
const answers = ref<Answers>({}),
  secret = reactive<Record<string, boolean>>({}),
  extra = reactive<Record<string, string>>({}),
  attempted = ref(false),
  notice = ref("");
const locked = computed(
  () =>
    props.busy || !!props.data.mine || props.data.closed || props.data.pending,
);
const shown = computed(() =>
  visibleQuestions(props.data.sheet.questions, answers.value),
);
const done = computed(
  () =>
    shown.value.filter(
      (q) => values(q).some((v) => v?.trim()) && !issue(q, values(q)),
    ).length,
);
const values = (q: Question) => answers.value[q.id] || [];
const order = reactive<Record<string, string[]>>({});
/** 同一份答题中顺序保持稳定，提交或刷新回显时使用服务器保存的最终答案。 */
watch(
  () => props.data,
  (data, old) => {
    if (data.mine) answers.value = data.mine;
    else if (old?.mine) answers.value = {};
    for (const q of data.sheet.questions) {
      // 初始化时自选默认私密，每次刷新按服务端有效名单剔除失效项。
      if (secret[q.id] === undefined)
        secret[q.id] = q.privacy === "PRIVATE" || q.privacy === "CHOICE";
      const old = order[q.id]?.filter((item) => q.options.includes(item));
      if (!data.mine && choice(q) && answers.value[q.id])
        answers.value[q.id] = values(q).filter((item) =>
          q.options.includes(item),
        );
      order[q.id] = !q.shuffle
        ? q.options
        : old
          ? [...old, ...q.options.filter((o) => !old.includes(o))]
          : shuffled(q.options);
      if (extra[q.id] && q.options.includes(extra[q.id].trim()))
        extra[q.id] = "";
    }
  },
  { immediate: true },
);
/** 多选支持取消；排序按点击先后记录名次，取消一项时自动顺延。 */
function choose(q: Question, label: string) {
  if (locked.value) return;
  const list = values(q);
  if (q.type === "SINGLE") answers.value[q.id] = [label];
  else
    answers.value[q.id] = list.includes(label)
      ? list.filter((x) => x !== label)
      : [...list, label];
}
function setValue(q: Question, event: Event, row = 0) {
  const group = (answers.value[q.id] ??= Array(
    q.type === "MATRIX" ? q.rows.length : 1,
  ).fill(""));
  group[row] = (event.target as HTMLInputElement).value;
}
/** 提交前滚动到第一处错误，保留已完成部分。 */
const root = ref<HTMLElement>();
async function send() {
  if (locked.value) return;
  attempted.value = true;
  notice.value = "";
  const payload = submission(props.data.sheet.questions, answers.value);
  if (shown.value.some((q) => issue(q, values(q)))) {
    await nextTick();
    root.value?.querySelector<HTMLElement>(".has-issue")?.focus();
    return;
  }
  if (!Object.keys(payload).length) {
    notice.value = "请至少完成一道题";
    return;
  }
  if (props.preview) {
    notice.value = "试填通过，未提交任何数据。";
    return;
  }
  emit("submit", payload);
}
</script>
<template>
  <div ref="root" class="sheet-stack">
    <div class="sheet-progress">
      <div class="sheet-row">
        <strong>{{
          data.mine
            ? "本轮已提交"
            : data.pending
              ? "尚未开始"
              : data.closed
                ? "已截止"
                : "答题进度"
        }}</strong
        ><small
          >{{ done }} / {{ shown.length }} 题{{
            shown.length < data.sheet.questions.length ? "（按选择显示）" : ""
          }}</small
        ><progress :max="shown.length || 1" :value="done" />
      </div>
      <small>{{
        data.sheet.frequency === "DAILY" ? "每天一次 · 北京时间" : "每人一次"
      }}</small>
    </div>
    <section
      v-for="(q, index) in shown"
      :key="q.id"
      class="sheet-question"
      tabindex="-1"
      :class="{ 'has-issue': attempted && issue(q, values(q)) }"
    >
      <div class="sheet-row">
        <span class="sheet-number">{{
          String(index + 1).padStart(2, "0")
        }}</span>
        <h4>
          <CommunityMessageBody compact :body="q.title" /><em
            v-if="q.required"
            aria-label="必答"
          >
            *</em
          >
        </h4>
        <span class="sheet-badge">{{ questionTypes[q.type] }}</span>
        <small v-if="q.directory"
          >{{ scopeNames[q.scope || "ALL"] }} · 系统{{
            q.candidate === "PERSON" ? "人员" : "部门"
          }}</small
        >
        <small v-if="!q.required">选填</small>
        <small v-if="q.type === 'MULTI'">{{
          q.min === q.max
            ? "选 " + q.max + " 项"
            : q.min === 1
              ? "最多选 " + q.max + " 项"
              : "选 " + q.min + " 至 " + q.max + " 项"
        }}</small>
        <small v-if="q.type === 'RANK'"
          >请按偏好依次点选全部选项，再次点击可取消</small
        >
      </div>
      <div
        v-if="['SINGLE', 'MULTI', 'RANK'].includes(q.type)"
        class="sheet-choices"
      >
        <button
          v-for="o in order[q.id]"
          :key="o"
          type="button"
          :aria-pressed="values(q).includes(o)"
          class="sheet-option"
          :disabled="
            locked ||
            (!values(q).includes(o) &&
              q.type === 'MULTI' &&
              values(q).length >= q.max)
          "
          @click="choose(q, o)"
        >
          <span class="sheet-check" :class="{ circle: q.type !== 'MULTI' }">{{
            values(q).includes(o)
              ? q.type === "RANK"
                ? values(q).indexOf(o) + 1
                : "✓"
              : ""
          }}</span>
          <CommunityMessageBody compact :body="o" /><small
            v-if="q.privateOptions?.includes(o)"
            >私密</small
          >
        </button>
      </div>
      <select
        v-else-if="q.type === 'SELECT'"
        :value="values(q)[0] || ''"
        :disabled="locked"
        :aria-label="q.title"
        @change="setValue(q, $event)"
      >
        <option value="">请选择</option>
        <option v-for="o in order[q.id]" :key="o" :value="o">
          {{ o }}{{ q.privateOptions?.includes(o) ? "（私密）" : "" }}
        </option>
      </select>
      <div v-else-if="q.type === 'MATRIX'" class="sheet-stack">
        <label v-for="(row, r) in q.rows" :key="row" class="sheet-flex"
          >{{ row
          }}<select
            :value="values(q)[r] || ''"
            :disabled="locked"
            @change="setValue(q, $event, r)"
          >
            <option value="">请选择</option>
            <option v-for="o in q.options" :key="o">{{ o }}</option>
          </select></label
        >
      </div>
      <div v-else-if="q.type === 'RATING' || q.type === 'NPS'">
        <div class="sheet-scale">
          <button
            v-for="n in q.type === 'NPS' ? 11 : 5"
            :key="n"
            type="button"
            :disabled="locked"
            :aria-pressed="
              values(q)[0] === String(q.type === 'NPS' ? n - 1 : n)
            "
            @click="answers[q.id] = [String(q.type === 'NPS' ? n - 1 : n)]"
          >
            {{ q.type === "NPS" ? n - 1 : "★ " + n }}
          </button>
        </div>
        <div class="sheet-between">
          <small>{{ q.type === "NPS" ? "完全不推荐" : "很不满意" }}</small
          ><small>{{ q.type === "NPS" ? "非常推荐" : "非常满意" }}</small>
        </div>
      </div>
      <textarea
        v-else-if="q.type === 'LONG'"
        rows="3"
        maxlength="2000"
        placeholder="请填写你的想法"
        :aria-label="q.title"
        :value="values(q)[0]"
        :disabled="locked"
        @input="setValue(q, $event)"
      />
      <input
        v-else
        :type="q.type === 'DATE' ? 'date' : 'text'"
        :inputmode="q.type === 'NUMBER' ? 'decimal' : 'text'"
        :maxlength="q.type === 'TEXT' ? 300 : 32"
        :placeholder="q.type === 'NUMBER' ? '请输入数字' : '请填写'"
        :aria-label="q.title"
        :value="values(q)[0]"
        :disabled="locked"
        @input="setValue(q, $event)"
      />
      <small v-if="choice(q) && !q.options.length"
        >暂无候选项，欢迎补充。</small
      >
      <form
        v-if="q.open && !data.closed && !data.pending && !preview && !data.mine"
        class="sheet-stack additions"
        @submit.prevent="
          extra[q.id]?.trim() &&
          emit('suggest', q.id, extra[q.id].trim(), secret[q.id])
        "
      >
        <div class="sheet-row">
          <strong>补充选项</strong>
          <label v-if="q.privacy === 'CHOICE'" class="sheet-row"
            >可见范围
            <select v-model="secret[q.id]" :disabled="busy">
              <option :value="true">私密</option>
              <option :value="false">公开</option>
            </select>
          </label>
          <small>{{
            secret[q.id] ? "仅你和发起人可见" : "公开给符合本题范围的参与者"
          }}</small>
        </div>
        <SheetDirectory
          v-if="q.directory"
          :candidate="q.candidate!"
          :scope="q.scope!"
          :selected="q.options"
          :disabled="busy"
          @pick="extra[q.id] = $event"
        />
        <div class="sheet-flex">
          <input
            :readonly="q.directory"
            v-model="extra[q.id]"
            aria-label="补充候选项"
            maxlength="80"
            :disabled="busy"
            :placeholder="
              q.directory
                ? '请先从系统名册选择'
                : q.candidate === 'PERSON'
                  ? '输入人员姓名'
                  : q.candidate === 'DEPT'
                    ? '输入部门名称'
                    : '补充一个候选项'
            "
            required
          />
          <button class="secondary" :disabled="busy || !extra[q.id]?.trim()">
            添加选项
          </button>
        </div>
      </form>
      <button
        v-if="!locked && !q.required && values(q).some(Boolean)"
        type="button"
        class="forum-text"
        @click="delete answers[q.id]"
      >
        清空本题
      </button>
      <em v-if="attempted && issue(q, values(q))" role="alert">{{
        issue(q, values(q))
      }}</em>
    </section>
    <small v-if="data.sheet.questions.some((q) => q.unavailable)"
      >当前部门范围内候选不足的题目已自动跳过。</small
    >
    <div
      v-if="!data.mine && !data.pending && shown.length && !data.closed"
      class="sheet-between"
    >
      <small>标有 * 的题目为必答题，整份一次提交。</small>
      <button class="primary" type="button" :disabled="busy" @click="send">
        {{
          preview
            ? "检查试填"
            : data.sheet.formKind === "POLL"
              ? "确认投票"
              : "提交问卷"
        }}
      </button>
    </div>
    <p v-if="notice" role="status">{{ notice }}</p>
  </div>
</template>
