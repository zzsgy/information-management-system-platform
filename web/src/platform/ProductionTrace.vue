<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, shallowRef } from "vue";
import { api } from "./api";
import { pickLabels, productionTime } from "./productionApi";
import { actions } from "./productionLeader";
import { batchOrigins } from "./productionMonitor";
import { processDeviation, processLabel } from "./productionStandards";
import { traceLocation, traceSteps, type TraceBatch, type TraceNode, type TraceTarget } from "./productionTrace";

const props = defineProps<{ target: TraceTarget }>();
const emit = defineEmits<{
  close: [];
  trend: [item: { batchId: string; batchNo: string; metricId: string }];
  alert: [item: { id: string; done: boolean; corrected: boolean }];
}>();

const modal = ref<HTMLDialogElement>(), pane = ref<HTMLElement>();
const controller = new AbortController();
const batch = shallowRef<TraceBatch>();
const error = ref("");
const location = ref<ReturnType<typeof traceLocation>>();
const selected = ref("");
const node = computed(() => batch.value?.nodes.find(n => n.key === selected.value));
const steps = computed(() => node.value ? traceSteps(node.value) : []);
const initialStep = computed(() => steps.value.find(s => s.metrics.some(m => m.id === location.value?.metricId)) ?? steps.value[0]);
const fields = computed(() => steps.value.flatMap(s => s.metrics));
const filled = computed(() => steps.value.reduce((n, s) => n + s.filled, 0));
const alerts = computed(() => batch.value?.alerts.filter(a => a.nodeKey === selected.value) ?? []);
// 移交节点归属分装间。原车间只能查看共享的移交状态和本方经办人。
const sharedHandoff = computed(() => batch.value?.nodes.some(n => n.key === "transfer" && !n.visible)
  ? batch.value.handoff : undefined);
const jobs: Record<string, string> = {
  DISPATCH: "指令送达", RECEIVE: "仓库签收", READY: "备料完成", HANDOVER: "物料交接", CHECK: "核对签字",
};
// 一次领料可以分多次交接，交接双方在备料和领料节点核对同一份记录。
const events = computed(() => batch.value?.jobEvents.filter(e => {
  if (selected.value === "instruction") return e.kind === "DISPATCH";
  if (selected.value === "prepare") return ["RECEIVE", "READY", "HANDOVER"].includes(e.kind);
  return selected.value === "pick" && ["HANDOVER", "CHECK"].includes(e.kind);
}));
const alarmState = { NEW: "待确认", ACK: "已确认", DONE: "已处理" };
const time = (iso?: string | null) => iso ? productionTime(iso) : "未记录";
const localTime = (id?: string | null) => fields.value.find(m => m.id === id)?.readings[0]?.revisions[0]?.value.replace("T", " ");

onMounted(() => {
  modal.value?.showModal();
  load();
});
onBeforeUnmount(() => controller.abort());

async function load() {
  error.value = "";
  try {
    const data = await api<TraceBatch>("/production/leader/batches/" + encodeURIComponent(props.target.batchId) + "/trace",
      { signal: controller.signal });
    batch.value = data;
    location.value = traceLocation(data, props.target);
    selected.value = location.value.nodeKey ?? "";
    await nextTick();
    modal.value?.querySelector('[aria-current="step"]')?.scrollIntoView({ block: "nearest" });
    reveal();
  } catch (e) {
    if (!controller.signal.aborted) error.value = (e as Error).message;
  }
}

function state(n: TraceNode) {
  if (!n.visible) return "无权限";
  if (n.state === "HISTORY") return "历史记录";
  if (n.state === "CLOSED") return "已完成";
  if (n.state === "OPEN") return n.pauses.some(p => !p.resumedAt) ? "已暂停" : "进行中";
  if (n.key === "instruction" && batch.value?.jobEvents.some(e => e.kind === "DISPATCH")) return "已送达";
  if (n.key === "prepare" && batch.value?.jobEvents.some(e => e.kind === "READY")) return "已备料";
  if (n.key === "pick" && batch.value?.jobEvents.some(e => e.kind === "CHECK")) return "已核对";
  if (batch.value?.dataOrigin === "ONLINE" && n.key === batch.value.nodeKey) return "当前节点";
  return n.enteredAt ? "已到达" : "未记录";
}

function reveal() {
  const target = pane.value?.querySelector(".pt-hit");
  const detail = target?.closest("details");
  if (detail) detail.open = true;
  target?.scrollIntoView({ block: "nearest" });
}

async function jumpToReading(alert: TraceBatch["alerts"][number]) {
  location.value = traceLocation(batch.value!, { ...props.target, ...alert });
  await nextTick();
  reveal();
}

function changeText(raw: string) {
  const data = JSON.parse(raw);
  if (data.sender_name) return data.sender_name + " · " + time(data.sent_at);
  const items = Object.entries(data.values || {}).map(([k, v]) => k + " " + v);
  return [data.reportNo, time(data.finishedAt), data.conclusion, ...items].join(" · ");
}
</script>

<template>
  <dialog ref="modal" class="pt-trace" aria-labelledby="pt-title" @click.self="modal?.close()" @close="emit('close')">
    <header class="pt-header">
      <div class="pt-row">
        <h2 id="pt-title">批次追溯</h2>
        <strong class="pt-number">{{ target.batchNo }}</strong>
        <template v-if="batch">
          <b>{{ batch.productName }}<template v-if="batch.recipeVersion"> · 工艺 V{{ batch.recipeVersion }}</template></b>
          <span v-if="batch.batchQuantity != null">{{ batch.batchQuantity }} {{ batch.batchUnit }}</span>
        </template>
      </div>
      <button class="pt-close" aria-label="关闭批次追溯" @click="modal?.close()">关闭 ×</button>
      <div v-if="batch" class="pt-row pt-sub">
        <span>{{ batchOrigins[batch.dataOrigin] }} · {{ batch.workshop }}</span>
        <span v-if="batch.dataOrigin !== 'ONLINE'">生产日期 {{ batch.historyDate || '未记录' }}</span>
        <span>{{ batch.dataOrigin === 'ONLINE' ? '建批' : '录入' }} {{ time(batch.createdAt) }}</span>
        <span v-if="batch.recordNo">记录单 {{ batch.recordNo }}</span>
        <span v-if="batch.procedureNo">规程 {{ batch.procedureNo }} {{ batch.procedureVersion }}</span>
        <span v-if="sharedHandoff">{{ sharedHandoff.senderName }} 移交于 {{ time(sharedHandoff.sentAt) }} ·
          {{ sharedHandoff.receivedAt ? '接收于 ' + time(sharedHandoff.receivedAt) : '待接收' }}</span>
      </div>
    </header>

    <div v-if="error" role="alert" class="pt-empty">
      {{ error }} <button class="pt-link" @click="load">重新加载</button>
    </div>
    <div v-else-if="!batch" role="status" class="pt-empty">正在读取批次记录…</div>
    <div v-else-if="!node" class="pt-empty">当前批次暂无可查阅的节点记录</div>

    <div v-else class="pt-layout">
      <nav class="pt-route" aria-label="批次流程">
        <div class="pt-row pt-split pt-navtitle">
          <b>生产流程</b><span class="pt-sub">{{ batch.nodes.length }} 个节点</span>
        </div>
        <select v-model="selected" aria-label="选择流程节点">
          <option v-for="(n, i) in batch.nodes" :key="n.key" :value="n.key" :disabled="!n.visible">
            {{ i + 1 }} · {{ n.name }} · {{ n.executionSite }} · {{ state(n) }}
          </option>
        </select>
        <div class="pt-list">
          <button v-for="(n, i) in batch.nodes" :key="n.key" class="pt-node"
            :aria-current="selected === n.key ? 'step' : undefined" :disabled="!n.visible"
            :class="{ 'pt-current': batch.dataOrigin === 'ONLINE' && n.key === batch.nodeKey }" @click="selected = n.key">
            <span class="pt-index">{{ i + 1 }}</span>
            <span>
              <b>{{ n.name }}</b>
              <span class="pt-sub">{{ n.executionSite }} · {{ state(n) }}</span>
            </span>
            <span v-if="n.visible && batch.alerts.some(a => a.nodeKey === n.key)" class="pt-warn" title="有预警记录" aria-label="有预警记录">!</span>
          </button>
        </div>
      </nav>

      <section ref="pane" :key="node.key" class="pt-pane" :aria-label="node.name + '追溯记录'">
        <div v-if="location?.missing && location.nodeKey === selected" class="pt-note" role="status">未找到对应的原始记录，以下展示可查阅的节点信息。</div>
        <div class="pt-row pt-split">
          <div class="pt-row">
            <h3>{{ node.displayNo }} {{ node.name }}</h3>
            <span class="pt-tag">{{ state(node) }}</span>
            <span class="pt-sub">{{ node.executionSite }}<template v-if="node.owner"> · 负责人 {{ node.owner }}</template></span>
          </div>
          <span v-if="fields.length">已填 <b>{{ filled }} / {{ fields.length }}</b> 项</span>
        </div>

        <div v-if="node.enteredAt || node.startedAt || node.endedAt || node.equipmentSnapshot" class="pt-info">
          <div v-if="node.enteredAt"><span class="pt-sub">进入节点</span>{{ time(node.enteredAt) }}</div>
          <div v-if="node.startedAt"><span class="pt-sub">{{ node.endedAt === node.startedAt ? '办理时间' : '开始时间' }}</span>{{ time(node.startedAt) }}</div>
          <div v-if="node.endedAt && node.endedAt !== node.startedAt"><span class="pt-sub">结束时间</span>{{ time(node.endedAt) }}</div>
          <div v-if="node.equipmentSnapshot"><span class="pt-sub">实际设备</span>{{ node.equipmentSnapshot }}</div>
        </div>
        <p v-if="node.parameters" class="pt-note">{{ node.parameters }}</p>
        <p v-for="p in node.pauses" :key="p.pausedAt" class="pt-note">
          {{ p.pausedBy }} 暂停于 {{ time(p.pausedAt) }} · {{ p.reason }} ·
          {{ p.resumedAt ? p.resumedBy + ' 恢复于 ' + time(p.resumedAt) : '尚未恢复' }}
        </p>

        <template v-if="alerts.length || node.issues.length">
          <h4>异常与处理</h4>
          <article v-for="a in alerts" :key="a.id" class="pt-record pt-alarm">
            <div class="pt-row pt-split">
              <b>{{ a.metricName }} · {{ a.direction === 'HIGH' ? '超上限' : '低于下限' }} {{ a.triggerValue }} {{ a.unit }}</b>
              <span>{{ a.corrected ? '读数已更正 · ' : '' }}{{ alarmState[a.status] }}</span>
            </div>
            <div class="pt-row pt-sub">
              <span>{{ time(a.triggeredAt) }} 触发 · V{{ a.rev }}</span>
              <span v-if="a.followId">{{ a.followState === 'DONE' ? '跟进已结束' : a.followState === 'REVIEW' ? '待确认反馈' : '跟进中' }}</span>
              <button class="pt-link" @click="jumpToReading(a)">定位实测</button>
              <button class="pt-link" @click="emit('alert', { id: a.id, done: a.status === 'DONE', corrected: a.corrected })">预警详情 ↗</button>
            </div>
            <p v-if="a.lastAction">{{ a.operator }} · {{ time(a.actedAt) }} · {{ actions[a.lastAction] }} {{ a.lastNote }}</p>
          </article>
          <article v-for="issue in node.issues" :key="issue.id" class="pt-record">
            <b>{{ issue.description }} · {{ issue.decision || '待处理' }}</b>
            <p class="pt-sub">{{ issue.reporter }} 于 {{ time(issue.createdAt) }} 上报 · 负责人 {{ issue.assignee }}</p>
            <p v-for="d in node.decisions.filter(d => d.issueId === issue.id)" :key="d.decidedAt">
              {{ d.decider }} · {{ time(d.decidedAt) }} · {{ d.decision }} {{ d.resolution }}
            </p>
          </article>
        </template>

        <template v-if="steps.length">
          <h4>{{ node.operations.length ? '详细步骤' : '填报记录' }} · {{ steps.length }}</h4>
          <details v-for="(s, i) in steps" :key="s.code" class="pt-step" :open="s === initialStep">
            <summary>
              <span>{{ i + 1 }}. {{ s.name }}</span>
              <span class="pt-sub">{{ s.metrics.length ? '已填 ' + s.filled + ' / ' + s.metrics.length : '操作说明' }}</span>
            </summary>
            <p v-if="s.note" class="pt-note">{{ s.note }}</p>
            <div v-for="m in s.metrics" :key="m.id" class="pt-field"
              :class="{ 'pt-hit': m.id === location?.metricId && !location.readingId }">
              <div class="pt-row">
                <b>{{ m.name }}</b>
                <span v-if="s.metrics.some(other => other.id !== m.id && other.name === m.name)" class="pt-sub">{{ m.formName }}</span>
                <span class="pt-sub" v-if="m.mode === 'MULTI'">{{ m.readings.length }} 次测量</span>
                <span v-if="!m.readings.length" class="pt-sub">{{ m.required ? '必填 · ' : '' }}未填报</span>
                <button v-if="node.stage === 'prod' && m.trendEnabled && m.valueType === 'NUMBER'" class="pt-link"
                  @click="emit('trend', { batchId: batch.id, batchNo: batch.batchNo, metricId: m.id })">批次趋势 ↗</button>
              </div>
              <p v-if="processLabel(m)" class="pt-sub">工艺标准 · {{ processLabel(m) }}</p>
              <p v-if="m.inputType === 'DURATION' && m.readings.length" class="pt-sub">
                <template v-if="localTime(m.durationStartId) && localTime(m.durationEndId)">
                  {{ localTime(m.durationStartId) }} → {{ localTime(m.durationEndId) }}
                </template>
                <template v-else>起止时间未完整记录</template>
              </p>
              <div v-for="r in m.readings" :key="r.id">
                <div v-for="(v, index) in r.revisions" :key="v.rev" class="pt-value"
                  :class="{ 'pt-old': index > 0, 'pt-hit': r.id === location?.readingId && (location.rev == null ? index === 0 : v.rev === location.rev) }">
                  <div>
                    <span v-if="m.mode === 'MULTI'" class="pt-sub">第 {{ r.occurrence }} 次 · </span>
                    <strong>{{ m.inputType === 'DATETIME' ? v.value.replace('T', ' ') : v.value }} {{ v.unit }}</strong>
                    <span v-if="r.revisions.length > 1" class="pt-sub"> · {{ index === 0 ? '当前' : '原记录' }} V{{ v.rev }}</span>
                    <div v-if="processDeviation(m, v.value)" class="pt-deviation">{{ processDeviation(m, v.value) }}</div>
                  </div>
                  <div class="pt-sub">
                    <div>{{ m.inputType === 'DURATION' ? '结束' : '实测' }} {{ time(v.measuredAt) }}<template v-if="v.pointTag"> · 位号 {{ v.pointTag }}</template></div>
                    <div>{{ v.recorder }} {{ v.rev > 1 ? '更正' : '登记' }} · {{ time(v.recordedAt) }}</div>
                  </div>
                  <div v-if="v.reason" class="pt-reason">更正原因 · {{ v.reason }}</div>
                </div>
              </div>
            </div>
          </details>
        </template>

        <template v-if="node.quality.length || (node.key === 'qc' && batch.qcDocumentNo)">
          <h4>请验与检验</h4>
          <p v-if="node.key === 'qc' && batch.qcDocumentNo" class="pt-note">本批采用 {{ batch.qcDocumentNo }} · {{ batch.qcResult }}</p>
          <article v-for="point in node.quality" :key="point.id" class="pt-record">
            <b>{{ point.code }} {{ point.name }} · {{ point.requests.length }} 次送样</b>
            <div v-for="q in point.requests" :key="q.id" class="pt-sample">
              <p>第 {{ q.seq }} 次送样 · {{ q.senderName }} · {{ time(q.sentAt) }} {{ q.rounds.length ? '' : ' · 待反馈' }}</p>
              <p class="pt-sub">{{ q.recorder }} 登记 · {{ time(q.recordedAt) }}</p>
              <p v-for="change in q.changes" :key="change.changedAt" class="pt-note">
                {{ change.operator }} · {{ time(change.changedAt) }} · {{ change.reason }}<br>
                {{ changeText(change.previous) }} → {{ changeText(change.revised) }}
              </p>
              <div v-for="r in q.rounds" :key="r.id" class="pt-sample">
                <b>{{ r.roundNo === 1 ? '初检' : '复检 · 第 ' + r.roundNo + ' 轮' }} · {{ r.reportNo }} · {{ r.conclusion }}</b>
                <p class="pt-sub">完成 {{ time(r.finishedAt) }} · {{ r.recorder }} 登记于 {{ time(r.recordedAt) }}</p>
                <p v-for="v in r.values" :key="v.metricId">{{ point.metrics.find(m => m.id === v.metricId)?.name }} {{ v.value }} {{ point.metrics.find(m => m.id === v.metricId)?.unit }}</p>
                <p v-for="change in r.changes" :key="change.changedAt" class="pt-note">
                  {{ change.operator }} · {{ time(change.changedAt) }} · {{ change.reason }}<br>
                  {{ changeText(change.previous) }} → {{ changeText(change.revised) }}
                </p>
              </div>
            </div>
          </article>
        </template>

        <template v-if="node.stage === 'prep' && batch.sourceVisible && batch.dataOrigin === 'ONLINE'">
          <h4>指令与领料</h4>
          <p v-if="batch.pickingState" class="pt-note">{{ pickLabels[batch.pickingState] }}</p>
          <article v-for="e in events" :key="e.id" class="pt-record">
            <b>{{ jobs[e.kind] }} · {{ time(e.occurredAt) }} {{ e.documentNo }}</b>
            <p v-if="e.materials">{{ e.materials }}</p>
            <p v-if="e.givers || e.receivers">{{ e.givers && '交料 ' + e.givers }} {{ e.receivers && '接收 ' + e.receivers }}</p>
            <p class="pt-sub">负责人 {{ e.owner }} · {{ e.recorder }} 登记于 {{ time(e.recordedAt) }}</p>
            <p v-if="e.note">{{ e.note }}</p>
          </article>
          <article v-for="m in batch.materials" :key="m.id" class="pt-record pt-row">
            <b>{{ m.name }}</b><span>计划 {{ m.planned }} {{ m.unit }}</span><span>已领 {{ m.received }} {{ m.unit }}</span><span>待领 {{ m.remaining }} {{ m.unit }}</span>
          </article>
        </template>

        <template v-if="node.key === 'transfer' && batch.handoff">
          <h4>车间交接</h4>
          <div class="pt-record">
            <p>移交 {{ batch.handoff.senderName }} · {{ time(batch.handoff.sentAt) }} <span v-if="batch.handoff.sentBy" class="pt-sub">{{ batch.handoff.sentBy }} 登记</span></p>
            <p v-if="batch.handoff.receivedAt">接收 {{ batch.handoff.receiverName }} · {{ time(batch.handoff.receivedAt) }} <span v-if="batch.handoff.receivedBy" class="pt-sub">{{ batch.handoff.receivedBy }} 登记</span></p>
            <p v-else>待接收</p>
          </div>
        </template>

        <template v-if="node.documents.length">
          <h4>办理凭据</h4>
          <article v-for="(d,i) in node.documents" :key="i" class="pt-record">
            <b>{{ d.documentType }} {{ d.documentNo }} {{ d.result }}</b>
            <p v-if="d.note">{{ d.note }}</p>
            <p class="pt-sub">{{ d.recorder }} 登记于 {{ time(d.submittedAt) }}</p>
          </article>
        </template>

        <p v-if="!steps.length && !node.quality.length && !node.documents.length && !node.issues.length && !alerts.length &&
          !events?.length && !node.startedAt && !(node.key === 'transfer' && batch.handoff)" class="pt-empty">此节点暂无办理记录</p>
      </section>
    </div>
  </dialog>
</template>

<style scoped src="./productionTrace.css"></style>
