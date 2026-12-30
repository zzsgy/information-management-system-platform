<script setup lang="ts">
import { computed, ref } from "vue";
import { api } from "./api";
import {
  type Answers,
  type Question,
  type SheetData,
  questionTypes,
  csvRow,
} from "./pollSheet";
import CommunityMessageBody from "./CommunityMessageBody.vue";
/** 只接收服务器已授权的统计数据。逐题分母使用实际有效答卷数。 */
const props = defineProps<{ data: SheetData; id: string; wall?: boolean }>();
const busy = ref(false),
  error = ref("");
const report = computed(() =>
  props.data.sheet.questions.map((q, index) => {
    const total =
      props.data.counts?.find((c) => c.question === q.id)?.total || 0;
    // 投票墙只使用公开候选与公开票，即使投屏的是发起人账号。
    const publicLabels = q.publicOptions ?? q.options;
    const privateLabels = props.wall
      ? []
      : (q.privateReport ?? q.privateOptions ?? []);
    const buckets =
      props.data.buckets?.filter(
        (v) => v.question === q.id && (!props.wall || !v.confidential),
      ) || [];
    const slots =
      q.type === "MATRIX"
        ? q.rows
        : q.type === "RANK"
          ? q.options.map((_, i) => "第 " + (i + 1) + " 名")
          : [""];
    const labels =
      q.type === "RATING"
        ? ["1", "2", "3", "4", "5"]
        : q.type === "NPS"
          ? Array.from({ length: 11 }, (_, i) => String(i))
          : publicLabels;
    // 评分显示均值。推荐度按推荐者占比减去贬损者占比计算。
    const score = total
      ? buckets.reduce(
          (sum, v) =>
            sum +
            v.votes *
              (q.type === "NPS"
                ? +v.label >= 9
                  ? 100
                  : +v.label <= 6
                    ? -100
                    : 0
                : +v.label),
          0,
        ) / total
      : 0;
    const summary =
      total && q.type === "RATING"
        ? "平均 " + score.toFixed(2) + " 分"
        : total && q.type === "NPS"
          ? "NPS " + score.toFixed(1)
          : "";
    return {
      q,
      total,
      index,
      summary,
      groups: slots.map((slot, i) => {
        // 同名的公开候选和私密补项分别计票，避免将私密票计入公开选项。
        const items = [
          ...labels.map((label) => ({ label, secret: false })),
          ...privateLabels.map((label) => ({ label, secret: true })),
        ].map(({ label, secret }) => {
          const votes = buckets
            .filter(
              (b) =>
                !!b.confidential === secret &&
                b.label === label &&
                b.slot === (slot ? i + 1 : 0),
            )
            .reduce((n, b) => n + b.votes, 0);
          return {
            label,
            secret,
            votes,
            pct: total ? Math.round((votes / total) * 1000) / 10 : 0,
          };
        });
        if (!["RATING", "NPS", "MATRIX"].includes(q.type))
          items.sort((a, b) => b.votes - a.votes);
        return { slot, items };
      }),
    };
  }),
);
/** 一次只在本机生成文件，不将回答上传至第三方。 */
function save(rows: string[], name: string) {
  const url = URL.createObjectURL(
    new Blob(["\uFEFF", ...rows], { type: "text/csv;charset=utf-8" }),
  );
  const link = document.createElement("a");
  link.href = url;
  link.download = name + ".csv";
  link.click();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}
/** 导出每项票数，矩阵行或排名分别成行。 */
function summaryFile() {
  const rows = [
    csvRow([
      "题序",
      "题目",
      "有效回答",
      "行或名次",
      "选项",
      "票数",
      "占比",
      "得分",
    ]),
  ];
  for (const r of report.value) {
    const prefix = [String(r.index + 1), r.q.title, String(r.total)];
    for (const g of r.groups) {
      if (!g.items.length) rows.push(csvRow([...prefix, "", "", "", "", ""]));
      for (const v of g.items)
        rows.push(
          csvRow([
            ...prefix,
            g.slot,
            v.secret ? v.label + "（私密）" : v.label,
            String(v.votes),
            v.pct + "%",
            r.summary,
          ]),
        );
    }
  }
  save(rows, "逐题统计");
}
/** 矩阵每行单列，排序保留名次，多选拆分为多列，避免拼接后丢失含分隔符的选项。 */
function columns(q: Question) {
  return q.type === "MATRIX"
    ? q.rows
    : q.type === "RANK"
      ? q.options.map((_, i) => "第" + (i + 1) + "名")
      : q.type === "MULTI"
        ? Array.from({ length: q.max }, (_, i) => "选择" + (i + 1))
        : [""];
}
/** 发起人显式导出时分页取答卷，任一页失败均不生成残缺文件。 */
async function exportAnswers() {
  busy.value = true;
  error.value = "";
  try {
    const questions = props.data.sheet.questions;
    const fields = questions.flatMap((q, n) =>
      columns(q).map((name, i) => ({
        title: n + 1 + ". " + q.title + (name ? " · " + name : ""),
        id: q.id,
        i,
      })),
    );
    const rows = [csvRow(fields.map((v) => v.title))];
    let after = 0,
      until = 0;
    do {
      const page: { items: Answers[]; next: number; until: number } = await api(
        "/community/polls/" +
          props.id +
          "/responses?after=" +
          after +
          "&until=" +
          until,
      );
      for (const a of page.items)
        rows.push(csvRow(fields.map((f) => a[f.id]?.[f.i] || "")));
      until = page.until;
      after = page.next;
    } while (after && after < until);
    save(rows, "答卷明细");
  } catch (e) {
    error.value = (e as Error).message;
  } finally {
    busy.value = false;
  }
}
</script>
<template>
  <div class="sheet-stack">
    <div class="sheet-between">
      <strong>共收到 {{ data.total }} 份答卷</strong>
      <div v-if="data.owner && !wall" class="sheet-row">
        <button class="secondary" @click="summaryFile">导出统计</button>
        <button
          class="secondary"
          :disabled="busy || !data.total"
          @click="exportAnswers"
        >
          {{ busy ? "导出中…" : "导出答卷" }}
        </button>
      </div>
    </div>
    <small
      >按每题有效回答计算占比，多选合计可超过 100%。{{
        data.owner && !wall
          ? "填空、数字、日期及简答内容可在答卷明细中查看。"
          : ""
      }}</small
    >
    <p v-if="error" role="alert" class="form-error">{{ error }}</p>
    <section v-for="r in report" :key="r.q.id" class="sheet-question">
      <div class="sheet-row">
        <b class="sheet-number">{{ r.index + 1 }}</b>
        <h4><CommunityMessageBody compact :body="r.q.title" /></h4>
        <span class="sheet-badge">{{ questionTypes[r.q.type] }}</span
        ><small>{{ r.total }} 份有效回答</small><b>{{ r.summary }}</b>
      </div>
      <div v-for="group in r.groups" :key="group.slot" class="sheet-results">
        <strong v-if="group.slot">{{ group.slot }}</strong>
        <div
          v-for="item in group.items"
          :key="String(item.secret) + item.label"
        >
          <div class="sheet-between">
            <span
              ><CommunityMessageBody compact :body="item.label" /><small
                v-if="item.secret"
              >
                · 私密</small
              ></span
            ><b>{{ item.votes }} 票 · {{ item.pct }}%</b>
          </div>
          <progress max="100" :value="item.pct" />
        </div>
      </div>
    </section>
  </div>
</template>
