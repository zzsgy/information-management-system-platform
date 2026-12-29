<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { addDemoReading, type DemoBatch, type DemoSession } from "./productionWallDemo";
import { productionTime } from "./productionApi";
import { timing } from "./productionWall";

const props = defineProps<{ session: DemoSession }>();
defineEmits<{ alerts: []; wall: [] }>();
const query = ref(""),
  filter = ref("全部"),
  selected = ref("SIM-HR-006"),
  input = ref<number | string>(""),
  result = ref("");
function status(b: DemoBatch) {
  if (b.dataOrigin !== "ONLINE") return "历史资料";
  if (b.stored) return "已入库";
  return "跟踪中";
}
const visible = computed(() =>
  props.session.demoBatches.filter(
    (b) =>
      (filter.value === "全部" || status(b) === filter.value) &&
      [b.batchNo, b.productName, b.row.nodeName, b.scenario, b.row.workshop]
        .join(" ")
        .toLowerCase()
        .includes(query.value.trim().toLowerCase()),
  ),
);
const batch = computed(() => visible.value.find((b) => b.id === selected.value) ?? visible.value[0]);
const readings = computed(() => props.session.demoRecords.filter((r) => r.batchId === batch.value?.id));
const alarms = computed(() => props.session.alerts.filter((a) => a.batchNo === batch.value?.batchNo));
const tasks = computed(() =>
  props.session.board.follows.filter((f) => alarms.value.some((a) => a.followId === f.id)),
);
watch(batch, () => {
  input.value = result.value = "";
});
function submit() {
  const a = addDemoReading(props.session, batch.value, Number(input.value));
  result.value = a
    ? (a.severe ? "严重预警" : "普通预警") + (a.direction === "HIGH" ? " · 超上限" : " · 低于下限")
    : "已保存，未触发新预警";
  input.value = "";
}
</script>
<template>
  <main class="demo-ledger" aria-label="全流程模拟批次">
    <section>
      <h2>
        生产明细 <small>{{ visible.length }} / {{ session.demoBatches.length }} 批</small>
      </h2>
      <div class="filters">
        <input type="search" aria-label="搜索演示批次" v-model="query" placeholder="产品、批号、工序或场景" />
        <select aria-label="演示批次范围" v-model="filter">
          <option v-for="s in ['全部', '跟踪中', '已入库', '历史资料']" :key="s">{{ s }}</option>
        </select>
      </div>
      <div class="entries">
        <button v-for="b in visible" :key="b.id" :aria-pressed="b === batch" @click="selected = b.id">
          <b>{{ b.batchNo }}</b
          ><small>{{ b.row.workshop }} · {{ b.productName }}</small>
          <span>{{ b.dataOrigin === "ONLINE" ? b.row.nodeName : status(b) }}　·　{{ b.scenario }}</span>
        </button>
        <p v-if="!visible.length">没有匹配的批次，请调整筛选条件。</p>
      </div>
    </section>
    <section v-if="batch" class="sheet">
      <small
        >{{ batch.row.workshop }} · {{ batch.productName }} · V{{ batch.productVersion }}　 /　{{
          status(batch)
        }}</small
      >
      <h2>{{ batch.batchNo }} · {{ batch.scenario }}</h2>
      <ol v-if="batch.dataOrigin === 'ONLINE'">
        <li
          v-for="(node, i) in batch.nodes"
          :key="node"
          :class="{ passed: i + 1 < batch.row.position, current: i + 1 === batch.row.position }"
        >
          {{ i + 1 }} {{ node }}
        </li>
      </ol>
      <p v-if="batch.dataOrigin === 'ONLINE'">
        {{ batch.row.owner }}　{{ batch.row.equipment }}　{{ batch.qc ? "全检 · " + batch.qc : "" }}
        <strong v-if="status(batch) === '跟踪中'">{{ timing(batch.row, Date.now()).notices.join(" · ") }}</strong>
      </p>
      <form
        v-if="
          batch.dataOrigin === 'ONLINE' && batch.row.nodeKey === '4' && !batch.row.endedAt && !batch.row.stopped
        "
        @submit.prevent="submit"
      >
        <label
          >模拟读数（分） · {{ batch.tag }}　<input
            v-model.number="input"
            type="number"
            step="any"
            required
            placeholder="输入新值"
        /></label>
        <button class="primary" :disabled="input === ''">模拟录入</button>
        <strong role="status">{{ result }}</strong>
      </form>
      <div class="links">
        <button @click="$emit('alerts')">异常预警 ↗</button><button @click="$emit('wall')">经营总览 ↗</button>
        <small>仅在本次演示中生效，重置或退出后清空</small>
      </div>
      <h3>批次记录</h3>
      <table>
        <thead>
          <tr>
            <th>表单 / 指标</th>
            <th>读数或结论</th>
            <th>位号 / 轮次</th>
            <th>记录时间</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="(r, i) in readings" :key="i">
            <td>{{ r.nodeName }} · {{ r.metricName || r.testName }}</td>
            <td>
              {{ r.value ?? r.conclusion ?? "待报告" }} {{ r.unit }} {{ (r.rev ?? 1) > 1 ? "· 已更正" : "" }}
            </td>
            <td>{{ r.testName ? "第 " + r.roundNo + " 轮" : r.pointTag || (r.mode === "MULTI" ? "第 " + r.occurrence + " 次" : "—") }}</td>
            <td>{{ r.measuredAt ? productionTime(r.measuredAt) : "—" }}</td>
          </tr>
        </tbody>
      </table>
      <p v-if="!readings.length">该批次尚未开始现场记录。</p>
      <h3 v-if="alarms.length">预警与跟进</h3>
      <p v-for="a in alarms" :key="a.id">
        <strong
          >{{ a.triggerValue }} 分 · {{ a.severe ? "严重" : "普通"
          }}{{ a.direction === "HIGH" ? "偏高" : "偏低" }}</strong
        >
        ·
        {{
          a.corrected ? "来源已更正" : a.status === "DONE" ? "已处理" : a.status === "ACK" ? "已确认" : "未确认"
        }}　{{ a.actions.map((x) => x.note).join(" · ") }}
      </p>
      <article v-for="f in tasks" :key="f.id">
        <b
          >{{ f.state === "DONE" ? "已结束" : f.state === "REVIEW" ? "待领导确认" : "跟进中" }}　{{ f.owner }}　{{
            f.advice
          }}</b
        >
        <p v-for="(entry, i) in session.logs[f.id]" :key="i">{{ entry }}</p>
      </article>
    </section>
  </main>
</template>
<style scoped>
.demo-ledger {
  display: grid;
  grid-template-columns: minmax(21rem, 32%) 1fr;
  gap: var(--gap);
  min-height: 0;
}
section {
  padding: 1.3rem;
  border-radius: 1rem;
  background: var(--panel);
  border: 1px solid var(--line);
  min-height: 0;
  overflow: auto;
}
section:first-child {
  display: flex;
  flex-direction: column;
  gap: 1rem;
}
.entries {
  overflow: auto;
}
h2 {
  font-size: 1.3rem;
  margin: 0;
}
h3 {
  margin: 1.4rem 0 0.6rem;
}
small,
th {
  color: var(--sub);
  font-size: 0.95rem;
}
.filters,
.links,
form,
ol {
  display: flex;
  align-items: center;
  gap: 0.7rem;
  flex-wrap: wrap;
}
.demo-ledger :is(button, input, select) {
  border: 1px solid var(--line);
  background: var(--raised);
  border-radius: 0.55rem;
  padding: 0.62rem 0.85rem;
}
.demo-ledger input {
  flex: 1;
  min-width: 8rem;
  cursor: text;
}
.demo-ledger .entries button {
  display: grid;
  width: 100%;
  grid-template-columns: 1fr auto;
  text-align: left;
  gap: 0.25rem;
  margin-bottom: 0.5rem;
  padding: 1rem;
}
.entries span {
  grid-column: 1/-1;
  color: var(--sub);
}
.demo-ledger button:hover,
.demo-ledger button[aria-pressed="true"],
li.current {
  background: var(--soft);
  border-color: var(--accent);
  color: var(--accent);
}
ol {
  list-style: none;
  padding: 0;
  gap: 0.4rem;
}
li {
  border: 1px solid var(--line);
  padding: 0.4rem 0.65rem;
  border-radius: 0.4rem;
  color: var(--muted);
}
li.passed {
  color: var(--green);
}
strong {
  color: var(--orange);
}
form,
article {
  background: var(--bg);
  padding: 1rem;
  border-radius: 0.7rem;
  margin-bottom: 1rem;
}
form label {
  display: flex;
  gap: 0.7rem;
  align-items: center;
}
form input {
  width: 9rem;
}
h2 small {
  margin-left: 0.7rem;
}
.demo-ledger .primary {
  background: var(--accent);
  color: var(--bg);
  font-weight: bold;
}
table {
  width: 100%;
  text-align: left;
  border-collapse: collapse;
}
td,
th {
  padding: 0.6rem;
  border-bottom: 1px solid var(--line);
}
@media (max-width: 850px) {
  .demo-ledger {
    grid-template-columns: 1fr;
    grid-template-rows: 32vh 1fr;
  }
}
</style>
