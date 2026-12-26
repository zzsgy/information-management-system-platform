<script setup lang="ts">
import { computed, onUnmounted, ref } from "vue";
import { ApiError, profile } from "./api";
import { uploadArchivePdf } from "./archiveFiles";
import { productionTime, productionWriter, productionLocal, productionUtc,
  type ProductionDetail, type QualityPoint, type QualityGroup, type QualityRequest, type QualityRound } from "./productionApi";

const props = defineProps<{ group: QualityGroup; batch: ProductionDetail; blocked: boolean }>();
const emit = defineEmits<{ saved: []; busy: [value: boolean]; editing: [value: boolean] }>();
const write = productionWriter();
const final = computed(() => props.group.nodeKey === "qc");
const locked = computed(() => final.value && props.group.state === "CLOSED");
const canConfirm = computed(() => final.value && props.group.writer && !locked.value &&
  props.batch.duties?.some(d => d.nodeKey === "qc" && d.personId === profile.value?.user.id));
const point = ref<QualityPoint>(), request = ref<QualityRequest>(), round = ref<QualityRound>();
const feedback = ref(false), correcting = ref(false), busy = ref(false), message = ref(""), error = ref("");
const at = ref(""), person = ref(""), report = ref(""), conclusion = ref(""), reason = ref("");
const values = ref<Record<string, string>>({});
const file = ref<File>(), upload = ref("");
let mounted = true;
onUnmounted(() => { mounted = false; });
// 已有纸单的录入和真实复检都新增轮次，只有授权更正才修改原记录。
function begin(p: QualityPoint, q?: QualityRequest, r?: QualityRound, editRequest = false) {
  point.value = p;
  request.value = q;
  round.value = r;
  feedback.value = !!q && !editRequest;
  correcting.value = !!r || editRequest;
  at.value = productionLocal(editRequest ? q?.sentAt : r?.finishedAt);
  person.value = q?.senderName || "";
  report.value = r?.reportNo || "";
  conclusion.value = r?.conclusion || "";
  values.value = Object.fromEntries(r?.values.map(v => [v.metricId, v.value]) || []);
  error.value = message.value = reason.value = upload.value = "";
  file.value = undefined;
  emit("editing", true);
}
function close() {
  point.value = undefined;
  error.value = "";
  emit("editing", false);
}
function chooseFile(event: Event) {
  file.value = (event.target as HTMLInputElement).files?.[0];
  upload.value = "";
}
// 模拟模板中的“检验结论”也作为原表文字指标保存，不要求中控重复抄写。
function isConclusion(metric: QualityPoint["metrics"][number]) {
  return metric.name === "检验结论" && metric.valueType === "TEXT";
}
async function submit(confirmed?: QualityRound) {
  busy.value = true;
  emit("busy", true);
  message.value = error.value = "";
  try {
    if (confirmed) {
      await write("/batches/" + props.batch.id + "/qc-confirm", "POST",
        { submissionId: confirmed.submissionId, version: props.batch.version });
      message.value = "已确认本批成品全检报告";
    } else {
      const edit = correcting.value;
      const common = { runVersion: props.group.version, reason: edit ? reason.value : undefined };
      if (!feedback.value) {
        const path = edit ? "/requests/" + request.value!.id : "/runs/" + props.group.id + "/requests";
        await write(path, edit ? "PUT" : "POST", { ...common, pointId: edit ? undefined : point.value!.id,
          sentAt: productionUtc(at.value), senderName: person.value });
      } else {
        if (file.value && !upload.value) {
          upload.value = await uploadArchivePdf(props.batch.id, file.value, () => mounted, text => message.value = text,
            "PRODUCTION_RECORD", "PLATFORM");
        }
        if (!mounted) return;
        const path = edit ? "/rounds/" + round.value!.id : "/requests/" + request.value!.id + "/rounds";
        const readings = point.value!.metrics.map(m => ({ metricId: m.id,
          value: isConclusion(m) ? conclusion.value : values.value[m.id]?.trim() })).filter(m => m.value);
        await write(path, edit ? "PUT" : "POST", { ...common, finishedAt: productionUtc(at.value), reportNo: report.value,
          conclusion: conclusion.value, values: readings, uploadId: upload.value || undefined });
      }
      message.value = edit ? "更正已保存，原内容已留存" : feedback.value ? "检验结果已登记" : "请验已登记，待反馈";
      close();
    }
    emit("saved");
  } catch (e) {
    if (e instanceof ApiError && e.status === 409) emit("saved");
    message.value = "";
    error.value = (e as Error).message;
  } finally { busy.value = false; emit("busy", false); }
}
function changeText(raw: string) {
  const data = JSON.parse(raw);
  if (data.sender_name) return data.sender_name + " · " + productionTime(data.sent_at);
  const items = Object.entries(data.values || {}).map(([k, v]) => k + " " + v);
  return [data.reportNo, productionTime(data.finishedAt), data.conclusion, ...items].join(" · ");
}
</script>

<template>
  <section class="pr-span pr-quality" :aria-label="final ? '成品全检' : '中间请验'">
    <div class="pr-actions">
      <h3>{{ final ? 'QC 成品全检' : '中间请验' }}</h3>
      <span class="pr-pill">{{ locked ? '已放行' : group.state === 'CLOSED' ? '已结束 · 仅回填已送样记录' : '纸质结果回填' }}</span>
    </div>
    <p v-if="final && batch.qcSubmissionId">已确认 {{ batch.qcDocumentNo }} · {{ batch.qcResult }}</p>
    <p v-else-if="final" class="muted">登记纸质结果后，由全检岗位选择本批采用的报告。</p>
    <p v-if="message" role="status" class="pr-success">{{ message }}</p>
    <p v-if="error" role="alert" class="pr-error">{{ error }}</p>
    <div v-for="p in group.points" :key="p.id" class="pr-checkpoint">
      <div class="pr-actions">
        <strong>{{ p.code }} · {{ p.name }}</strong>
        <small>{{ p.requests.length }} 次送样 · {{ p.requests.filter(q => !q.rounds.length).length }} 次待反馈</small>
        <button type="button" v-if="group.writer && group.state === 'OPEN'" :disabled="blocked || busy || !!point" class="secondary"
          @click="begin(p)">登记送样</button>
      </div>
      <article v-for="q in p.requests" :key="q.id" class="pr-sample">
        <div class="pr-actions">
          <strong>第 {{ q.seq }} 次送样 · {{ q.senderName }}</strong>
          <span class="pr-pill">{{ q.rounds.length ? '已有反馈' : '待反馈' }}</span>
          <button v-if="group.writer && !locked" type="button" class="secondary" :disabled="blocked || busy || !!point"
            @click="begin(p,q)">{{ q.rounds.length ? '登记复检' : '回填初检' }}</button>
          <button v-if="group.corrector && !locked" type="button" class="text-button" :disabled="blocked || busy || !!point"
            @click="begin(p,q,undefined,true)">更正送样</button>
        </div>
        <small>送样 {{ productionTime(q.sentAt) }} · {{ q.recorder }} 于 {{ productionTime(q.recordedAt) }} 录入</small>
        <details v-if="q.changes.length">
          <summary>送样更正记录（{{ q.changes.length }}）</summary>
          <p v-for="c in q.changes" :key="c.changedAt">{{ c.operator }} · {{ productionTime(c.changedAt) }} · {{ c.reason }}<br>
            {{ changeText(c.previous) }} → {{ changeText(c.revised) }}</p>
        </details>
        <div v-for="r in q.rounds" :key="r.id" class="pr-feedback">
          <strong>{{ r.roundNo === 1 ? '初检' : '复检 · 第 ' + r.roundNo + ' 轮' }} · {{ r.reportNo }} · {{ r.conclusion }}</strong>
          <small>完成 {{ productionTime(r.finishedAt) }} · {{ r.recorder }} 于 {{ productionTime(r.recordedAt) }} 录入</small>
          <div class="pr-actions">
            <template v-for="m in p.metrics" :key="m.id">
              <span v-if="!isConclusion(m)">{{ m.name }} {{ r.values.find(v => v.metricId === m.id)?.value ?? '—' }} {{ m.unit }}</span>
            </template>
            <button v-if="group.corrector && !locked" type="button" class="text-button" :disabled="blocked || busy || !!point"
              @click="begin(p,q,r)">更正结果</button>
            <span v-if="batch.qcSubmissionId === r.submissionId" class="pr-pill">本批已采用</span>
            <button v-else-if="canConfirm" type="button" class="secondary" :disabled="blocked || busy || !!point"
              @click="submit(r)">确认全检结果</button>
          </div>
          <details v-if="r.changes.length">
            <summary>结果更正记录（{{ r.changes.length }}）</summary>
            <p v-for="c in r.changes" :key="c.changedAt">{{ c.operator }} · {{ productionTime(c.changedAt) }} · {{ c.reason }}<br>
              {{ changeText(c.previous) }} → {{ changeText(c.revised) }}</p>
          </details>
        </div>
      </article>
      <form v-if="point?.id === p.id" class="pr-fieldset pr-sample" @submit.prevent="submit()">
        <strong class="pr-span">{{ correcting ? '授权更正' : feedback ? '检验结果' : '新增请验' }} · {{ p.name }}
          {{ request ? ' · 第 ' + request.seq + ' 次送样' : '' }}</strong>
        <label>{{ feedback ? '检验完成时间' : '送样时间' }}<input v-model="at" required type="datetime-local" step="1" /></label>
        <template v-if="feedback">
          <label>纸质报告号<input required maxlength="120" v-model.trim="report" /></label>
          <label class="pr-span">检验结论<input required maxlength="500" v-model.trim="conclusion" /></label>
          <label v-for="m in p.metrics.filter(m => !isConclusion(m))" :key="m.id">{{ m.name }} {{ m.unit }}
            <input v-model.trim="values[m.id]" :required="!!round?.values.some(v => v.metricId === m.id)"
              :inputmode="m.valueType === 'NUMBER' ? 'decimal' : 'text'" maxlength="1500" />
          </label>
          <label v-if="!correcting" class="pr-span">报告原件（可选）<input type="file" accept=".pdf,.doc,.docx,.xls,.xlsx,.png,.jpg,.jpeg" @change="chooseFile" /></label>
        </template>
        <label v-else>实际送检人<input required maxlength="100" v-model.trim="person" /></label>
        <label v-if="correcting" class="pr-span">更正原因<input required maxlength="600" v-model.trim="reason" /></label>
        <div class="pr-span pr-actions">
          <button type="submit" class="primary" :disabled="busy">{{ correcting ? '保存更正' : feedback ? '保存检验结果' : '保存请验' }}</button>
          <button type="button" class="secondary" :disabled="busy" @click="close">取消</button>
        </div>
      </form>
    </div>
  </section>
</template>
