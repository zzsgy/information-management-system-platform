<script setup lang="ts">
import ProductionBatchRoute from "./ProductionBatchRoute.vue";
import { ref, computed, watch, onBeforeUnmount } from "vue";
import { api, dateTime, profile } from "./api";
import ProductionEquipmentField from "./ProductionEquipmentField.vue";
import {
  downloadProductionAttachment,
  nodeWorkshop,
  productionWriter,
  type ProductionDetail,
  type ProductionEquipment,
  type ProductionRoute,
  type ProductionSubmission,
} from "./productionApi";
import { uploadArchivePdf } from "./archiveFiles";
import MarkdownImageView from "./MarkdownImageView.vue";
import type { MarkdownImageDraft } from "./markdownImages";
import EmptyState from "./EmptyState.vue";

/** 组件由批次主键分开挂载，文件和输入不会随批次选择混用。 */
const props = defineProps<{
  batch: ProductionDetail;
  route: ProductionRoute;
  admin: boolean;
  canSubmit: boolean;
  equipmentItems: ProductionEquipment[];
}>();
const emit = defineEmits<{ saved: []; busy: [locked: boolean] }>();
const showRecipe = ref(false);
/** 管理员仅可维护当前或下一节点；原始材料可在所属节点单独补录。 */
const currentIndex = computed(() =>
  props.route.nodes.findIndex((n) => n.key === props.batch.nodeKey),
);
const assigned = (key:string)=>props.batch.duties?.some(d=>d.nodeKey===key&&d.personId===profile.value?.user.id);
const progressNodes = computed(() =>
  props.route.nodes.slice(currentIndex.value, currentIndex.value + 2).filter(n=>!props.batch.productId || assigned(n.key)),
);
const evidenceNodes=computed(()=>props.route.nodes.filter(n=>!props.batch.productId||assigned(n.key)));
const canProgress=computed(()=>props.batch.productId?props.canSubmit&&props.batch.pickingState==="CHECKED"&&progressNodes.value.length>0:props.admin);
const nextNode = ref(progressNodes.value[0]?.key||props.batch.nodeKey),
  equipment = ref(props.batch.equipment || "");
const chosenNode = computed(() => progressNodes.value.find(n => n.key === nextNode.value));
watch(
  () => props.batch.version,
  () => {
    nextNode.value = progressNodes.value[0]?.key||props.batch.nodeKey;
    equipment.value = props.batch.equipment || "";
  },
);
watch(nextNode, (key) => {
  equipment.value =
    key === props.batch.nodeKey ? props.batch.equipment || "" : "";
});
watch(progressNodes,nodes=>{if(!nodes.some(n=>n.key===nextNode.value))nextNode.value=nodes[0]?.key||""});
/** 保留用户填写的原始单据信息；提交成功后才清空。 */
const formNode = ref(evidenceNodes.value.find(n=>n.key===props.batch.nodeKey)?.key||evidenceNodes.value[0]?.key||""),
  documentType = ref(""),
  documentNo = ref(""),
  note = ref(""),
  result = ref("");
watch([evidenceNodes,()=>props.batch.nodeKey],([nodes,current],previous)=>{
  if(formNode.value===previous?.[1] || !nodes.some(n=>n.key===formNode.value))formNode.value=nodes.find(n=>n.key===current)?.key||nodes[0]?.key||"";
});
const fileInput = ref<HTMLInputElement>(),
  file = ref<File | null>(null),
  uploadId = ref("");
const busy = ref(false),
  progress = ref(""),
  message = ref(""),
  error = ref("");
const writeSubmission = productionWriter(),
  writeQc = productionWriter(),
  writeNode = productionWriter();
let mounted = true;
onBeforeUnmount(() => {
  mounted = false;
});
watch(busy, (locked) => emit("busy", locked), { flush: "sync" });

/** 替换文件后重新检测，避免失效会话继续绑定原件。 */
function selectFile(event: Event) {
  file.value = (event.target as HTMLInputElement).files?.[0] || null;
  uploadId.value = "";
  progress.value = "";
}
/** 全检确认采用管理员选定的原件记录，单独保存成品检验摘要。 */
async function confirmQc(item: ProductionSubmission) {
  error.value = ""; message.value = ""; busy.value = true;
  try {
    await writeQc("/batches/" + props.batch.id + "/qc-confirm", "POST", {submissionId:item.id, version:props.batch.version});
    message.value = "本批全检结果已核对，并已同步至大屏。";
    emit("saved");
  } catch (failure) { error.value = (failure as Error).message; }
  finally { busy.value = false; }
}
/** 修改本批次办理进度并提交原先读取的版本，冲突时由页面刷新最新记录。 */
async function updateNode() {
  busy.value = true;
  error.value = "";
  message.value = "";
  try {
    await writeNode("/batches/" + props.batch.id + "/node", "PUT", {
      nodeKey: nextNode.value,
      equipment: equipment.value.trim(),
      version: props.batch.version,
    });
    message.value = "批次进度已更新。";
    emit("saved");
  } catch (failure) {
    error.value = (failure as Error).message;
  } finally {
    busy.value = false;
  }
}
/** 先取得检测完成的上传会话，再一并登记单据、结果、备注和原件。 */
async function submit() {
  error.value = "";
  message.value = "";
  if (
    !documentType.value.trim() ||
    !(
      documentNo.value.trim() ||
      result.value.trim() ||
      note.value.trim() ||
      file.value
    )
  ) {
    error.value = "请填写资料名称，并提供单据编号、结果、说明或一个附件。";
    return;
  }
  busy.value = true;
  try {
    if (file.value && !uploadId.value) {
      uploadId.value = await uploadArchivePdf(
        props.batch.id,
        file.value,
        () => mounted,
        (text) => (progress.value = text),
        "PRODUCTION_RECORD",
        "PLATFORM",
      );
    }
    if (!mounted) return;
    await writeSubmission(
      "/batches/" + props.batch.id + "/submissions",
      "POST",
      {
        nodeKey: formNode.value,
        documentType: documentType.value.trim(),
        documentNo: documentNo.value.trim(),
        result: result.value.trim(),
        note: note.value.trim(),
        uploadId: uploadId.value || undefined,
      },
    );
    documentType.value = "";
    documentNo.value = "";
    result.value = "";
    note.value = "";
    if (fileInput.value) fileInput.value.value = "";
    file.value = null;
    uploadId.value = "";
    progress.value = "";
    message.value = "单据已提交，可在下方查看本次记录。";
    emit("saved");
  } catch (failure) {
    error.value = (failure as Error).message;
  } finally {
    busy.value = false;
  }
}
const previewId=ref(""),previewText=ref(""),previewError=ref(""),previewBusy=ref(false);
const previewImages=ref<MarkdownImageDraft[]>([]);
async function readText(item:ProductionSubmission){
  if(!item.attachment)return;
  previewId.value=item.id;previewText.value="";previewImages.value=[];previewError.value="";previewBusy.value=true;
  try{
    const result=await api<{body:string;images:MarkdownImageDraft[]}>("/production/batches/"+props.batch.id+"/attachments/"+item.attachment.id+"/text");
    if(previewId.value===item.id){previewText.value=result.body;previewImages.value=result.images}
  }catch(e){if(previewId.value===item.id)previewError.value=(e as Error).message}
  finally{if(previewId.value===item.id)previewBusy.value=false}
}
/** 文件名称来自当前批次的记录，下载时由服务端再次核验访问权。 */
async function download(item: ProductionSubmission) {
  if (!item.attachment) return;
  error.value = "";
  try {
    await downloadProductionAttachment(props.batch.id, item.attachment);
  } catch (failure) {
    error.value = (failure as Error).message;
  }
}
</script>
<template>
  <section class="pr-card pr-detail">
    <header>
      <div>
        <p class="pr-eyebrow">{{ batch.workshop }} · {{ route.name }}</p>
        <h2>{{ batch.productName }}</h2>
        <p class="pr-batch-no">{{ batch.batchNo }}<template v-if="batch.recipeVersion"> · 工艺 V{{ batch.recipeVersion }}</template></p>
      </div>
      <span class="pr-pill">{{ batch.nodeName }}</span>
    </header>
    <details v-if="batch.productId && batch.executionRoute" class="pr-timeline" @toggle="showRecipe = ($event.target as HTMLDetailsElement).open">
      <summary>查看本批生产工艺</summary>
      <ProductionBatchRoute v-if="showRecipe" :route="batch.executionRoute" :version="batch.recipeVersion" />
    </details>
    <dl class="pr-snapshot">
      <div>
        <dt>当前位置</dt>
        <dd>{{ batch.location }}</dd>
      </div>
      <div>
        <dt>使用设备</dt>
        <dd>{{ batch.equipment || "待登记" }}</dd>
      </div>
      <div>
        <dt>最近更新</dt>
        <dd>{{ dateTime(batch.updatedAt) }}</dd>
      </div>
    </dl>
    <p v-if="batch.qcResult" class="pr-qc">
      <strong>全检结果</strong> {{ batch.qcResult }}
      <small v-if="batch.qcDocumentNo">（{{ batch.qcDocumentNo }}）</small>
    </p>
    <details v-if="batch.history.length" class="pr-timeline">
      <summary>查看已登记的工序历程（{{ batch.history.length }}）</summary>
      <ol>
        <li v-for="(entry, index) in batch.history" :key="index">
          <time>{{ dateTime(entry.changedAt) }}</time> · {{ entry.nodeName }} ·
          {{ entry.location
          }}<span v-if="entry.equipment"> · {{ entry.equipment }}</span>
        </li>
      </ol>
    </details>
    <section v-if="batch.alarms?.length" aria-label="本批次报警">
      <h3>本批次报警</h3>
      <article v-for="alarm in batch.alarms" :key="alarm.id" class="pr-record">
        <div>
          <strong>{{ alarm.sampleAlarm ? "模拟报警 · " : "" }}{{ alarm.equipment }} · {{ alarm.instrument }}</strong>
          <span :class="alarm.active ? 'pr-warn' : 'muted'">{{ alarm.active ? "未恢复" : "已恢复" }}</span>
        </div>
        <p>{{ alarm.workshop }} · {{ alarm.nodeName }} · 触发 {{ alarm.value }} {{ alarm.unit }} /
          {{ alarm.direction === "HIGH" ? "上限" : "下限" }} {{ alarm.limitValue }} {{ alarm.unit }}</p>
        <small>发生于 {{ dateTime(alarm.occurredAt) }}<template v-if="alarm.resolvedAt"> · 恢复于 {{ dateTime(alarm.resolvedAt) }}</template></small>
      </article>
    </section>
    <form v-if="canProgress" class="pr-form" @submit.prevent="updateNode">
      <h3>维护批次进度</h3>
      <fieldset class="pr-fieldset" :disabled="busy">
        <label
          >办理节点<select v-model="nextNode">
            <option v-for="n in progressNodes" :key="n.key" :value="n.key">
              {{ n.key === batch.nodeKey ? "当前" : "下一步" }} · {{ n.name }}
            </option>
          </select></label
        >
        <ProductionEquipmentField v-if="chosenNode" v-model="equipment" :items="equipmentItems"
          :workshop="nodeWorkshop(chosenNode.location)" :node-name="chosenNode.name" />
        <p v-if="nextNode === 'release'" class="pr-span muted">
          进入 QA
          放行前，需要全检节点的报告单号及结果，也需要放行节点的放行凭据单号。
        </p>
        <p v-if="nextNode === 'stored'" class="pr-span muted">
          正式入库需要入库节点单据上的入库单号。
        </p>
        <div class="pr-span">
          <button
            type="submit"
            class="primary"
            :disabled="
              nextNode === batch.nodeKey &&
              equipment.trim() === (batch.equipment || '')
            "
          >
            保存进度
          </button>
        </div>
      </fieldset>
    </form>
    <form v-if="canSubmit && (batch.productId?evidenceNodes.length:!admin)" class="pr-form" @submit.prevent="submit">
      <h3>提交节点单据</h3>
      <fieldset class="pr-fieldset" :disabled="busy">
        <label
          >所属节点<select v-model="formNode" required>
            <option
              v-for="(n, index) in evidenceNodes"
              :key="n.key"
              :value="n.key"
            >
              {{ index + 1 }} · {{ n.name }}
            </option>
          </select></label
        >
        <label
          >资料名称<input
            v-model="documentType"
            required
            maxlength="100"
            placeholder="如备料单、检验报告、入库单"
        /></label>
        <label
          >单据编号<input
            v-model="documentNo"
            maxlength="120"
            placeholder="按原单填写"
        /></label>
        <label
          >结果或处理结论<input
            v-model="result"
            maxlength="500"
            placeholder="按单据填写实际结果"
        /></label>
        <label class="pr-span"
          >记录说明<textarea
            v-model="note"
            maxlength="2000"
            rows="3"
            placeholder="填写本节点的办理事项或需要说明的情况"
          ></textarea>
        </label>
        <label class="pr-span"
          >原始附件<input
            ref="fileInput"
            type="file"
            accept=".pdf,.doc,.docx,.xls,.xlsx,.jpg,.jpeg,.png"
            @change="selectFile"
          /><small
            >可上传一份 PDF、Word、Excel 或 JPG、PNG 图片，最大 50 MB。</small
          ></label
        >
        <div class="pr-span">
          <button class="primary" type="submit">
            {{ busy ? "正在提交…" : "提交单据" }}
          </button>
          <span v-if="progress" role="status" class="muted">{{
            progress
          }}</span>
        </div>
      </fieldset>
    </form>
    <p v-if="error" class="form-error" role="alert">{{ error }}</p>
    <p v-if="message" class="pr-success" role="status">{{ message }}</p>
    <section class="pr-history">
      <h3>
        本批可查看的单据
        <small>{{ batch.submissions.length }}</small>
      </h3>
      <EmptyState
        v-if="!batch.submissions.length"
        title="当前没有可查看的单据"
      />
      <article
        v-for="item in batch.submissions"
        :key="item.id"
        class="pr-record"
      >
        <div>
          <strong>{{ item.documentType }}</strong
          ><span
            >{{ item.nodeName
            }}<template v-if="item.documentNo">
              · {{ item.documentNo }}</template
            ></span
          >
        </div>
        <p v-if="item.result">结果：{{ item.result }}</p>
        <span v-if="batch.qcSubmissionId === item.id" class="pr-pill">已核对的全检依据</span>
        <button v-else-if="(batch.productId?assigned('qc') && canSubmit:admin) && batch.nodeKey === 'qc' && item.nodeKey === 'qc' && item.result && item.documentNo" class="secondary" type="button" :disabled="busy" @click="confirmQc(item)">确认全检结果</button>
        <p v-if="item.note">{{ item.note }}</p>
        <button
          v-if="item.attachment"
          type="button"
          class="text-button"
          @click="download(item)"
        >
          下载 {{ item.attachment.name }}
        </button>
        <button v-if="item.attachment && /\.(docx|xlsx?|pdf)$/i.test(item.attachment.name)" type="button" class="text-button" @click="readText(item)">识别并查看电子单据</button>
        <template v-if="previewId===item.id"><p v-if="previewBusy">正在识别…</p><p v-if="previewError" role="alert">{{previewError}}，可下载原件核对。</p><MarkdownImageView v-if="previewText" class="pr-doc-text" :value="previewText" :images="previewImages" article/></template>
        <small>{{ item.submittedBy }}  · {{ dateTime(item.submittedAt) }}</small>
      </article>
    </section>
  </section>
</template>
