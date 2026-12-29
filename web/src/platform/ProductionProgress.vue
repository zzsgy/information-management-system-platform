<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { pickLabels } from "./productionApi";
import { clock, day, duration, materialMilestones, progressRows, timing, type WallRow } from "./productionWall";

/** 仅使用领导总览已经授权的批次。当前选择按批次主键保留，不按产品名、批号或列表顺序定位。 */
const props = defineProps<{
  canTrace?: boolean;
  rows: WallRow[];
  now: number;
  initialBatch?: string;
  initialScope?: "active" | "prod" | "stored" | "timing";
}>();
const emit = defineEmits<{ trace: [row: WallRow]; inspect: [row: WallRow]; trend: [row: WallRow] }>();
const phases = [
  { key: "prep", name: "投产前" }, { key: "prod", name: "生产" }, { key: "pack", name: "分装" },
  { key: "inspect", name: "待检与检验" }, { key: "qa", name: "放行" }, { key: "stored", name: "入库" },
];
const site = ref(""), scope = ref<string>(props.initialScope || ""), keyword = ref("");
const selected = ref(props.initialBatch || "");
const sites = computed(() => [...new Set(props.rows.map(r => r.site))].sort());
const visible = computed(() => progressRows(props.rows, site.value, scope.value, keyword.value, props.now));
const batch = computed(() => visible.value.find(r => r.id === selected.value) || visible.value[0]);
const elapsed = computed(() => batch.value && timing(batch.value, props.now));
const phase = computed(() => phases.findIndex(s => s.key === batch.value?.stage));
const jobs = computed(() => batch.value ? materialMilestones(batch.value) : []);
const status = computed(() => {
  const r = batch.value;
  if (r.stage === "stored") return "已入库";
  if (r.stopped) return "已暂停";
  if (r.stage === "prep" && r.pickingState) return r.pickingState === "CHECKED" ? "领料完成，待投产" : pickLabels[r.pickingState];
  return r.endedAt ? "已结束，等待下一节点" : "进行中";
});

function reset() {
  site.value = scope.value = keyword.value = "";
}
watch([() => props.initialBatch, () => props.initialScope], ([id, filter]) => {
  reset();
  scope.value = filter || "";
  selected.value = id || "";
});
// 后台刷新会重排列表，批次仍在可见范围时不改变选择。
watch(batch, current => { if (current) selected.value = current.id; }, { immediate: true });
const moment = (at: string) => day(Date.parse(at)).slice(5) + " " + clock(at).slice(0, 5);
</script>

<template>
  <section class="pp" aria-label="批次进度">
    <div class="pp-filter">
      <div><h2>批次进度</h2><span>{{ visible.length }} 批</span></div>
      <select v-model="site" aria-label="实际车间">
        <option value="">全部车间</option>
        <option v-for="s in sites" :key="s" :value="s">{{ s }}</option>
      </select>
      <select v-model="scope" aria-label="进度范围">
        <option value="">全部阶段</option>
        <option value="active">跟踪中</option>
        <option value="timing">时间提醒</option>
        <option v-for="p in phases" :key="p.key" :value="p.key">{{ p.key === 'stored' ? '今日入库' : p.name }}</option>
      </select>
      <input type="search" v-model="keyword" placeholder="搜索产品、批号或节点" aria-label="搜索产品、批号或节点" />
      <button type="button" :disabled="!site && !scope && !keyword" @click="reset">重置</button>
    </div>
    <div v-if="batch && elapsed" class="pp-body">
      <div class="pp-list" role="group" aria-label="跟踪批次">
        <button v-for="r in visible" :key="r.id" class="pp-row" :aria-pressed="batch.id === r.id" @click="selected = r.id">
          <strong>{{ r.productName }}</strong><span>{{ r.site }}</span>
          <span>{{ r.batchNo }}</span><b>{{ r.nodeName }}</b>
        </button>
      </div>
      <div class="pp-detail" :key="batch.id">
        <div class="pp-title">
          <div>
            <h3>{{ batch.productName }}</h3>
            <div class="pp-meta">
              <span>总批号 <b>{{ batch.batchNo }}</b></span>
              <span v-if="batch.recipeVersion">工艺 V{{ batch.recipeVersion }}</span>
              <span v-if="batch.batchQuantity">{{ batch.batchQuantity }} {{ batch.batchUnit }}</span>
            </div>
          </div>
          <div class="pp-actions">
            <button v-if="canTrace" @click="emit('trace', batch)">批次追溯</button>
            <button @click="emit('inspect', batch)">批次时效</button>
            <button v-if="batch.stage === 'prod'" class="pp-trend" @click="emit('trend', batch)">查看工序趋势 ↗</button>
          </div>
        </div>
        <div class="pp-current">
          <div>
            <span>当前节点 · 第 {{ batch.position }} / {{ batch.steps }} 个</span>
            <div class="pp-node"><strong>{{ batch.nodeName }}</strong><span>{{ status }}</span></div>
          </div>
          <div v-if="batch.stage !== 'stored'" class="pp-timer">
            <span>{{ batch.endedAt ? "结束后等待" : "节点历时" }}</span>
            <strong>{{ duration(batch.endedAt ? elapsed.wait : elapsed.total) }}</strong>
          </div>
          <div class="pp-meta">
            <span>执行车间 <b>{{ batch.site }}</b><template v-if="batch.site !== batch.workshop"> · 归属 {{ batch.workshop }}</template></span>
            <span>岗位负责人 <b>{{ batch.owner || "—" }}</b></span>
            <span v-if="batch.equipment">设备 <b>{{ batch.equipment }}</b></span>
            <span>{{ batch.stage === 'prod' ? '工序开始' : '进入节点' }} <b>{{ moment(batch.startedAt) }}</b></span>
            <span v-if="batch.endedAt">结束 <b>{{ moment(batch.endedAt) }}</b></span>
          </div>
          <div v-if="elapsed.notices.length" class="pp-notice">
            时间提醒　{{ elapsed.notices.join(' · ') }}
            <template v-if="batch.staleName"> · {{ batch.staleName }}{{ batch.measuredAt ? ' · 上次实测 ' + moment(batch.measuredAt) : '' }}</template>
          </div>
        </div>
        <ol aria-label="生产阶段" class="pp-phases">
          <li v-for="(p, i) in phases" :key="p.key" :class="{passed: i < phase}" :aria-current="i === phase ? 'step' : undefined">
            <span>{{ i < phase ? '✓' : i + 1 }}</span>{{ p.name }}
          </li>
        </ol>
        <div class="pp-jobs">
          <div class="pp-caption"><h3>生产指令与领料</h3><span>实际办理时间</span></div>
          <ol v-if="jobs.length">
            <li v-for="job in jobs" :key="job.name" :class="{pending: job.waiting, done: job.at && !job.waiting}">
              <strong>{{ job.name }}</strong>
              <time v-if="job.at" :datetime="job.at" :title="day(Date.parse(job.at)) + ' ' + clock(job.at)">{{ moment(job.at) }}</time>
              <span v-else>—</span>
              <small>{{ job.waiting ? job.status : job.at ? "已完成" : "未记录" }}<template v-if="job.count"> · {{ job.count }} 次</template></small>
            </li>
          </ol>
          <p v-else>暂无可查看的指令与领料记录</p>
        </div>
      </div>
    </div>
    <p v-else class="pp-empty">{{ rows.length ? "没有符合筛选条件的批次" : "暂无跟踪中或今日入库的批次" }}</p>
  </section>
</template>
<style scoped>
.pp {
  display: grid;
  grid-template-rows: auto minmax(0, 1fr);
  gap: .85em;
  height: 100%;
  min-width: 0;
  color: var(--text);
  overflow-wrap: anywhere;
}
.pp-filter, .pp-filter > div, .pp-actions, .pp-title, .pp-meta, .pp-node, .pp-caption {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: .65em;
}
.pp-filter > div { margin-right: auto; }
.pp-filter span, .pp-caption span, .pp-meta, .pp-empty, .pp-jobs p { color: var(--sub); font-size: .9em; }
.pp-filter :is(select, input), .pp button {
  background: var(--panel);
  color: var(--text);
  border: 1px solid var(--line);
  border-radius: .52em;
  padding: .5em .85em;
  font-size: .9em;
}
.pp-filter input { width: 17em; }
.pp-filter select { min-width: 8em; width:auto; }
.pp button:disabled { opacity: .48; }
.pp button:enabled:hover { border-color: var(--borderOn); background: var(--raised); }
.pp-body {
  display: grid;
  grid-template-columns: minmax(0, 31fr) minmax(0, 69fr);
  min-height: 0;
  gap: .9em;
}
.pp-list, .pp-detail, .pp-empty {
  background: var(--panel);
  border: 1px solid var(--line);
  border-radius: .84em;
  overflow: auto;
  min-width: 0;
}
.pp-empty, .pp-jobs p { display: grid; place-items: center; padding: 2em; }
.pp-list { padding: .45em; }
.pp-list .pp-row {
  width: 100%;
  padding: .85em 1em;
  border-color: transparent;
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(4em, 34%);
  text-align: left;
  align-items: center;
  gap: .35em .7em;
  color: var(--sub);
}
.pp-row strong { color: var(--text); font-size: 1.08em; }
.pp-row b, .pp-row span:nth-child(2) { text-align: right; }
.pp-row span:nth-child(2) { font-size: .9em; }
.pp-row b { font-weight: 500; }
.pp-row + .pp-row { margin-top: .25em; }
.pp-list .pp-row[aria-pressed="true"] {
  background: var(--soft);
  border-color: var(--borderOn);
  box-shadow: inset .22em 0 var(--accent);
}
.pp-row[aria-pressed="true"] :is(strong, b) { color: var(--accent); }
.pp-detail {
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  gap: 1.25em;
  padding: 1.35em 1.55em;
}
.pp-title, .pp-caption { justify-content: space-between; }
.pp-title h3 { font-size: 1.3em; margin: 0 0 .35em; }
.pp-meta { gap: .25em 1.3em; }
.pp-meta b { color: var(--text); }
.pp-actions .pp-trend { color: var(--accent); background: var(--soft); border-color: var(--borderOn); }
.pp-current {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  gap: 1em;
  padding: 1.15em 1.3em;
  border-radius: .65em;
  background: var(--raised);
  color: var(--sub);
}
.pp-current > div > span { font-size: .9em; }
.pp-timer { text-align: right; }
.pp-timer strong, .pp-node strong { display: block; line-height: 1.4; font-size: 1.65em; color: var(--text); }
.pp-node span { color: var(--accent); }
.pp-current .pp-meta, .pp-notice { grid-column: 1/-1; }
.pp-notice { color: var(--orange); font-size: .92em; }
.pp ol { margin: 0; padding: 0; list-style: none; display: grid; }
.pp-phases { grid-template-columns: repeat(6, minmax(0, 1fr)); }
.pp-phases li {
  position: relative;
  display: grid;
  justify-items: center;
  text-align: center;
  gap: .45em;
  font-size: .93em;
  color: var(--muted);
}
.pp-phases li:not(:last-child)::after {
  content: "";
  position: absolute;
  top: 1em;
  left: calc(50% + 1.3em);
  width: calc(100% - 2.6em);
  height: 2px;
  background: var(--line);
}
.pp-phases li.passed::after { background: var(--borderOn); }
.pp-phases span {
  display: grid;
  place-items: center;
  width: 2em;
  height: 2em;
  border-radius: 50%;
  background: var(--raised);
}
.pp-phases .passed span { background: var(--soft); color: var(--accent); }
.pp-phases [aria-current] { color: var(--accent); font-weight: 600; }
.pp-phases [aria-current] span { color: var(--bg); background: var(--accent); }
.pp-jobs { border-top: 1px solid var(--line); padding-top: 1.2em; }
.pp-caption h3 { font-size: 1.08em; }
.pp-jobs ol { margin-top: .85em; grid-template-columns: repeat(5, minmax(0, 1fr)); gap: .6em; }
.pp-jobs li {
  display: grid;
  justify-items: center;
  gap: .35em;
  color: var(--muted);
  padding: .85em .25em;
  background: var(--route);
  border-radius: .5em;
  font-size: .94em;
}
.pp-jobs li:is(.done,.pending) { color: var(--text); }
.pp-jobs time { color: var(--sub); }
.pp-jobs .done small { color: var(--accent); }
.pp-jobs .pending small { color: var(--orange); }
@media (max-width: 1080px), (max-height: 780px) {
  .pp-detail { gap: .9em; padding: 1em; }
  .pp-current { padding: .9em 1.1em; gap: .65em; }
  .pp-jobs { padding-top: .9em; }
}
@media (max-width: 900px) {
  .pp { height: auto; }
  .pp-body { grid-template-columns: minmax(0, 1fr); }
  .pp-list { max-height: 14em; }
  .pp-filter { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)) auto; }
  .pp-filter > div { grid-column: 1/-1; }
  .pp-filter select { min-width: 0; }
  .pp-filter input { width: 100%; grid-column: 1/3; grid-row: 3; }
  .pp-filter button { grid-column: 3; grid-row: 2; }
}
@media (max-width: 640px) {
  .pp-title h3 { font-size: 1.13em; }
  .pp-timer strong, .pp-node strong { font-size: 1.28em; }
  .pp-jobs ol { grid-template-columns: minmax(0, 1fr); }
  .pp-jobs li { grid-template-columns: 1fr 1.3fr 1fr; align-items: center; }
  .pp-jobs small { text-align: center; }
  .pp-filter input { grid-column: 1/-1; }
}
</style>
