<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { profile, dateTime } from "./api";
import {
  pickLabels,
  productionWriter,
  type ProductionCatalog,
  type ProductionDetail,
  type ProductionRoute,
} from "./productionApi";
const props = defineProps<{
  batch: ProductionDetail;
  route: ProductionRoute;
  catalog: ProductionCatalog;
  canSubmit: boolean;
}>();
const emit = defineEmits<{ saved: []; busy: [value: boolean] }>();
const me = computed(() => profile.value?.user.id),
  lead = computed(() => props.batch.leadId === me.value);
const assignments = computed(() => props.batch.duties || []);
const owned = computed(() =>
  assignments.value.filter((d) => d.personId === me.value),
);
const nodeName = (key: string) =>
  props.route.nodes.find((n) => n.key === key)?.name || key;
const named = (key: string) =>
  assignments.value.find((d) => d.nodeKey === key)?.name || "";
const labels: Record<string, string> = {
  DISPATCH: "登记指令送达",
  RECEIVE: "签收指令并开始备料",
  READY: "备料完成，登记备料单",
  HANDOVER: "登记本次物料交接",
  CHECK: "按领料单核对签字",
};
const job = computed(
  () =>
    ({
      DRAFT: "DISPATCH",
      SENT: "RECEIVE",
      RECEIVED: "READY",
      READY: "HANDOVER",
      PARTIAL: "HANDOVER",
      DELIVERED: "CHECK",
    })[props.batch.pickingState || ""] || "",
);
const shortClose = ref(false);
const kind = computed(() =>
  shortClose.value && props.batch.pickingState === "PARTIAL"
    ? "CHECK"
    : job.value,
);
const node = computed(() =>
  kind.value === "DISPATCH"
    ? "instruction"
    : kind.value === "CHECK"
      ? "pick"
      : "prepare",
);
const permitted = computed(
  () =>
    props.canSubmit &&
    owned.value.some(
      (d) =>
        d.nodeKey === node.value ||
        (kind.value === "HANDOVER" && d.nodeKey === "pick"),
    ),
);
const relevantDocs = computed(() =>
  props.batch.submissions.filter(
    (s) =>
      s.nodeKey === node.value ||
      (kind.value === "HANDOVER" && s.nodeKey === "pick"),
  ),
);
const nowLocal = () => {
  const t = new Date();
  return new Date(t.getTime() - t.getTimezoneOffset() * 60000)
    .toISOString()
    .slice(0, 16);
};
const at = ref(nowLocal()),
  givers = ref(""),
  receivers = ref(""),
  note = ref(""),
  docNo = ref(""),
  evidence = ref("");
const replacing = ref(false),
  signed = ref(false),
  slipPicker = ref("");
watch(
  () => named("pick"),
  (n) => (slipPicker.value = n),
  { immediate: true },
);
const lines = ref<{ materialId: string; lot: string; quantity: string }[]>([]);
const assignNode = ref("instruction"),
  person = ref(""),
  issueNode = ref(""),
  description = ref("");
const decisions = ref<Record<string, { decision: string; resolution: string }>>(
  {},
);
const busy = ref(false),
  error = ref(""),
  message = ref("");
const write = productionWriter();
function resetLines() {
  const m = props.batch.materials?.find((m) => m.remaining > 0);
  lines.value = m ? [{ materialId: m.id, lot: "", quantity: "" }] : [];
}
watch(
  () => props.batch.id,
  () => {
    resetLines();
    issueNode.value =
      owned.value.find((d) => d.nodeKey === props.batch.nodeKey)?.nodeKey ||
      owned.value[0]?.nodeKey ||
      "";
  },
  { immediate: true },
);
watch(() => props.batch.jobEvents?.length, resetLines);
watch(
  () => props.batch.issues,
  () => {
    for (const i of props.batch.issues || [])
      decisions.value[i.id] ??= { decision: "继续办理", resolution: "" };
  },
  { immediate: true },
);
watch(
  [assignNode, assignments],
  () =>
    (person.value =
      assignments.value.find((d) => d.nodeKey === assignNode.value)?.personId ||
      ""),
  { immediate: true },
);
async function record(action: string, body: object) {
  busy.value = true;
  emit("busy", true);
  error.value = "";
  message.value = "";
  try {
    await write("/batches/" + props.batch.id + "/jobs/" + action, "POST", body);
    message.value = "已保存。";
    emit("saved");
    return true;
  } catch (e) {
    error.value = (e as Error).message;
    return false;
  } finally {
    busy.value = false;
    emit("busy", false);
  }
}
async function act() {
  const ok = await record("MATERIAL", {
    kind: kind.value,
    occurredAt: new Date(at.value).toISOString(),
    documentNo: docNo.value,
    evidenceId: evidence.value || null,
    givers: givers.value,
    receivers: receivers.value,
    note: note.value,
    slipPicker: slipPicker.value,
    substitute: replacing.value,
    signed: signed.value,
    acceptShort: shortClose.value,
    lines: kind.value === "HANDOVER" ? lines.value : [],
  });
  if (ok) {
    at.value = nowLocal();
    givers.value = "";
    receivers.value = "";
    note.value = "";
    docNo.value = "";
    evidence.value = "";
    signed.value = false;
    replacing.value = false;
    shortClose.value = false;
    resetLines();
  }
}
async function report() {
  if (
    await record("REPORT", {
      nodeKey: issueNode.value,
      description: description.value,
    })
  )
    description.value = "";
}
</script>
<template>
  <section class="pr-card pr-form">
    <header>
      <h2>岗位办理</h2>
      <strong>{{ batch.batchNo }}</strong>
    </header>
    <p>
      <b>{{ pickLabels[batch.pickingState || ""] }}</b> · 批次负责人
      {{ catalog.people.find((p) => p.id === batch.leadId)?.name }}
    </p>
    <ul>
      <li v-for="m in batch.materials" :key="m.id">
        {{ m.name }} · 计划 {{ m.planned }} {{ m.unit }}，已收 {{ m.received }}
        {{ m.unit }}，{{ batch.pickingState === "CHECKED" ? "未领" : "待交" }}
        {{ m.remaining }} {{ m.unit }}
      </li>
    </ul>
    <details>
      <summary>批次指令和各节点负责人</summary>
      <p>
        生产批量 {{ batch.batchQuantity }} {{ batch.batchUnit }} · 工艺规程
        {{ batch.procedureNo }} / {{ batch.procedureVersion }} · 批生产记录
        {{ batch.recordNo }}
      </p>
      <p>
        制定 {{ batch.authorName }} · 批准 {{ batch.approverName }} · QA 审核
        {{ batch.reviewerName }}
      </p>
      <ol>
        <li v-for="n in route.nodes" :key="n.key">
          {{ n.name }} · {{ named(n.key) }} <small>{{ n.parameters }}</small>
        </li>
      </ol>
      <form
        v-if="lead && canSubmit"
        @submit.prevent="
          record('ASSIGN', { nodeKey: assignNode, personId: person })
        "
      >
        <fieldset class="pr-fieldset" :disabled="busy">
          <label
            >分配节点<select v-model="assignNode">
              <option v-for="n in route.nodes" :value="n.key">
                {{ n.name }}
              </option>
            </select></label
          >
          <label
            >节点负责人<select required v-model="person">
              <option v-for="p in catalog.people" :value="p.id">
                {{ p.name }} · {{ p.employeeNo }}
              </option>
            </select></label
          >
          <button class="secondary">保存岗位分工</button>
        </fieldset>
      </form>
    </details>
    <label
      v-if="
        batch.pickingState === 'PARTIAL' &&
        owned.some((d) => d.nodeKey === 'pick') &&
        batch.issues?.some(
          (i) =>
            i.decision === '继续办理' &&
            ['pick', 'prepare'].includes(i.nodeKey),
        )
      "
      ><span
        ><input type="checkbox" v-model="shortClose" />
        按已处理差异，以实收数量完成短收核对</span
      ></label
    >
    <template v-if="kind"
      ><h3>{{ labels[kind] }}</h3>
      <p>
        本步负责人 {{ named(node)
        }}<span v-if="kind === 'HANDOVER'">
          · 领料负责人 {{ named("pick") }}</span
        >
      </p>
      <form v-if="permitted" @submit.prevent="act">
        <fieldset class="pr-fieldset" :disabled="busy">
          <label
            >实际{{
              kind === "DISPATCH"
                ? "送达"
                : kind === "RECEIVE"
                  ? "签收"
                  : "办理"
            }}时间<input required type="datetime-local" v-model="at"
          /></label>
          <label v-if="kind === 'HANDOVER'"
            >单据所列领料人<input required v-model.trim="slipPicker"
          /></label>
          <label v-if="kind === 'HANDOVER'"
            >仓库实际交料人员（全部）<input
              required
              v-model.trim="givers"
              placeholder="多人用顿号分隔"
          /></label>
          <label
            >{{
              kind === "HANDOVER"
                ? "生产实际领料人员（全部）"
                : kind === "CHECK"
                  ? "领料单核对签字人"
                  : kind === "RECEIVE"
                    ? "仓库实际签收人"
                    : "实际经办人"
            }}<input required v-model.trim="receivers"
          /></label>
          <label
            >单据编号<input
              v-model.trim="docNo"
              :required="
                ['CHECK', 'DISPATCH', 'READY'].includes(kind) && !evidence
              "
          /></label>
          <label
            >关联已提交的节点单据<select v-model="evidence">
              <option value="">选择本批单据</option>
              <option v-for="s in relevantDocs" :value="s.id">
                {{ s.documentType }} ·
                {{
                  s.documentNo || s.attachment?.name || dateTime(s.submittedAt)
                }}
              </option>
            </select></label
          >
          <div v-if="kind === 'HANDOVER'" class="pr-span">
            <h3>本次实际领取</h3>
            <div v-for="(row, i) in lines" :key="i" class="pr-entry-row">
              <label
                >物料<select v-model="row.materialId" required>
                  <option
                    v-for="m in batch.materials?.filter((m) => m.remaining > 0)"
                    :value="m.id"
                  >
                    {{ m.name }} · 待交 {{ m.remaining }} {{ m.unit }}
                  </option>
                </select></label
              >
              <label
                >实际物料批号<input required v-model.trim="row.lot"
              /></label>
              <label
                >本次实收数量<input
                  required
                  type="number"
                  min="0.00000001"
                  step="any"
                  v-model="row.quantity"
              /></label>
              <button
                type="button"
                class="text-button"
                :disabled="lines.length === 1"
                @click="lines.splice(i, 1)"
              >
                移除
              </button>
            </div>
            <button
              type="button"
              class="secondary"
              @click="lines.push({ materialId: '', lot: '', quantity: '' })"
            >
              添加交接明细
            </button>
            <label
              ><span
                ><input type="checkbox" v-model="replacing" />
                有人代领，补充实际代领情况</span
              ></label
            >
          </div>
          <label class="pr-span"
            >{{ replacing ? "代领人及代领说明" : "办理说明"
            }}<textarea
              :required="replacing || shortClose"
              v-model.trim="note"
            />
          </label>
          <label v-if="kind === 'CHECK'" class="pr-span"
            ><span
              ><input type="checkbox" required v-model="signed" />
              已按《领料单》逐项核对并签字</span
            ></label
          >
          <button class="primary" type="submit">{{ labels[kind] }}</button>
        </fieldset>
      </form>
    </template>
    <details v-if="batch.jobEvents?.length">
      <summary>交接和签收记录（{{ batch.jobEvents.length }}）</summary>
      <article v-for="e in batch.jobEvents" :key="e.id" class="pr-record">
        <strong>{{ labels[e.kind] }} · {{ dateTime(e.occurredAt) }}</strong>
        <p>
          {{ e.materials }} {{ e.givers && "交料 " + e.givers }} ·
          {{ e.receivers }} ·
          {{
            e.documentNo ||
            batch.submissions.find((s) => s.id === e.evidenceId)?.documentType
          }}
        </p>
        <small
          >当时负责人 {{ e.owner }} · {{ e.recorder }} 于
          {{ dateTime(e.recordedAt) }} 登记</small
        >
        <p v-if="e.note">{{ e.note }}</p>
      </article>
    </details>
    <h3>批次异常及待办</h3>
    <p v-if="!batch.issues?.length">本批暂无已登记异常。</p>
    <article v-for="i in batch.issues" :key="i.id" class="pr-record">
      <strong>{{ nodeName(i.nodeKey) }} · {{ i.decision || "待处理" }}</strong>
      <p>{{ i.description }}</p>
      <small
        >{{ i.reporter }} 于 {{ dateTime(i.createdAt) }} 上报 · 负责人
        {{ i.assignee }}</small
      >
      <p v-for="d in batch.decisions?.filter((d) => d.issueId === i.id)">
        {{ dateTime(d.decidedAt) }} · {{ d.decider }} · {{ d.decision }} ·
        {{ d.resolution }}
      </p>
      <form
        v-if="lead && canSubmit && i.decision !== '继续办理' && decisions[i.id]"
        @submit.prevent="
          record('DECIDE', { issueId: i.id, ...decisions[i.id] })
        "
      >
        <fieldset :disabled="busy" class="pr-fieldset">
          <label
            >处理决定<select v-model="decisions[i.id]!.decision">
              <option>继续办理</option>
              <option>暂停跟进</option>
            </select></label
          >
          <label
            >处理说明<input
              required
              v-model.trim="decisions[i.id]!.resolution" /></label
          ><button class="secondary">登记决定</button>
        </fieldset>
      </form>
    </article>
    <details v-if="owned.length && canSubmit">
      <summary>上报异常</summary>
      <form @submit.prevent="report">
        <fieldset class="pr-fieldset" :disabled="busy">
          <label
            >发生节点<select required v-model="issueNode">
              <option v-for="d in owned" :value="d.nodeKey">
                {{ nodeName(d.nodeKey) }}
              </option>
            </select></label
          >
          <label
            >差异或异常描述<textarea
              required
              maxlength="1600"
              v-model.trim="description"
            /></label
          ><button class="secondary">提交并通知批次负责人</button>
        </fieldset>
      </form>
    </details>
    <p v-if="error" class="pr-error" role="alert">{{ error }}</p>
    <p v-if="message" role="status">{{ message }}</p>
  </section>
</template>
