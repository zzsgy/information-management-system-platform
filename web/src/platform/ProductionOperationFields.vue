<script setup lang="ts">
import { computed, ref } from "vue";
import { processError, processLabel } from "./productionStandards";
import {
  clearMissingTimes, cloneRecipe, newForm, newMetric, pastedNames, renameSource, sameTime, setInputType, setRecordingMode, timeChoices,
  type StepForm, type TemplateMetric, type TemplateStep,
} from "./productionTemplates";

/** 普通记录项归属详细步骤，请验项目始终保留在独立的请验表内。 */
const props = defineProps<{ step: TemplateStep; operation?: string; inspection?: StepForm }>();
const emit = defineEmits<{ snapshot: [] }>();
const forms = computed(() => props.inspection ? [props.inspection] : props.step.forms.filter(f => !f.testPoints.length));
const rows = computed(() => forms.value.map(form => ({
  form, fields: form.metrics.filter(m => props.inspection || m.operationCode === props.operation),
})).filter(group => group.fields.length));
const formIndex = ref(0);
const paste = ref(false), bulk = ref(""), error = ref("");
const details = ref<TemplateMetric>();
const times = computed(() => timeChoices(props.step));

function chooseType(m: TemplateMetric, event: Event) {
  setInputType(m, (event.target as HTMLSelectElement).value as TemplateMetric["inputType"]);
  clearMissingTimes(props.step);
}
/** 无表时随首项创建，已有多张表时由用户指定，不改变历史表的归属。 */
function append(names: string[], duration = false) {
  error.value = "";
  if (!names.length || names.some(name => name.includes("\t") || name.length > 120)) {
    error.value = "请只粘贴一列，每行一个名称，最多 120 字。";
    return;
  }
  let form = forms.value[formIndex.value] || forms.value[0];
  if (!form && props.step.forms.length >= 50) {
    error.value = "本工序已配置 50 张请验表，请在工序设置中为生产记录表留出位置。";
    return;
  }
  if ((form?.metrics.length || 0) + names.length > 200) {
    error.value = "每张记录表最多 200 项，请在工序设置中另建一张表。";
    return;
  }
  emit("snapshot");
  if (!form) {
    form = newForm(props.step.forms);
    form.name = (props.step.name || "生产").slice(0, 115) + "记录表";
    props.step.forms.push(form);
  }
  for (const name of names) {
    const metric = newMetric(form.metrics, props.operation, name);
    if (duration) setInputType(metric, "DURATION");
    form.metrics.push(metric);
  }
  paste.value = false;
  bulk.value = "";
}
/** 同一张表可含多个步骤，只交换本步骤内两个记录项的位置。 */
function move(form: StepForm, from: TemplateMetric, to: TemplateMetric) {
  emit("snapshot");
  const a = form.metrics.indexOf(from), b = form.metrics.indexOf(to);
  [form.metrics[a], form.metrics[b]] = [to, from];
}
function duplicate(form: StepForm, item: TemplateMetric, blank: boolean) {
  emit("snapshot");
  const field = newMetric(form.metrics, props.operation);
  form.metrics.splice(form.metrics.indexOf(item) + 1, 0, blank ? field : { ...cloneRecipe(item), code: field.code });
  details.value = undefined;
}
function remove(form: StepForm, item: TemplateMetric) {
  emit("snapshot");
  form.metrics.splice(form.metrics.indexOf(item), 1);
  if (!form.metrics.length && !props.inspection) props.step.forms.splice(props.step.forms.indexOf(form), 1);
  clearMissingTimes(props.step);
  details.value = undefined;
  formIndex.value = 0;
}
</script>
<template>
  <div class="pe-fields">
    <template v-for="{form, fields} in rows" :key="form.code">
      <strong v-if="forms.length > 1" class="pe-hint">{{ form.name }}</strong>
      <div class="pe-cols pe-labels" aria-hidden="true"><span>记录项名称</span><span>填写类型</span><span>单位</span><span>监测项目</span><span>必填</span><span></span></div>
      <div v-for="(m, i) in fields" :key="i" class="pe-field">
        <div class="pe-cols">
          <label><span>记录项名称</span><input v-model.trim="m.name" aria-label="记录项名称" maxlength="120" placeholder="填写名称" /></label>
          <label><span>填写类型</span><select :value="m.inputType" aria-label="填写类型" @change="chooseType(m, $event)">
            <option value="TEXT">文本</option><option value="NUMBER">数值</option><option value="DATETIME">日期时间</option>
            <option v-if="!inspection" value="DURATION">自动时长</option>
          </select></label>
          <label><span>单位</span><input v-model.trim="m.unit" aria-label="单位" maxlength="40" :disabled="m.inputType !== 'NUMBER'" :placeholder="m.inputType === 'NUMBER' ? '选填' : '—'" /></label>
          <label><span>监测项目</span><input v-model.trim="m.project" aria-label="监测项目" list="pe-projects" maxlength="120" :disabled="m.inputType !== 'NUMBER'" :placeholder="m.inputType === 'NUMBER' ? '选择或输入' : '—'" /></label>
          <label class="pe-check"><input v-model="m.required" type="checkbox" aria-label="必填" /><span>必填</span></label>
          <div class="pe-tools">
            <button aria-label="上移记录项" :disabled="!i" @click="move(form, m, fields[i-1])">↑</button>
            <button aria-label="下移记录项" :disabled="i === fields.length - 1" @click="move(form, m, fields[i+1])">↓</button>
            <button aria-label="记录项设置" title="编码、频次及复制" :aria-expanded="details === m" @click="details = details === m ? undefined : m">⋯</button>
            <button class="pe-remove" aria-label="删除记录项" :disabled="!!inspection && form.metrics.length === 1" @click="remove(form, m)">×</button>
          </div>
        </div>
        <div v-if="m.inputType === 'DURATION'" class="pe-duration">
          <div class="pe-pair">
            <label>开始时间
              <select v-model="m.startRef" aria-label="开始时间">
                <option :value="undefined">选择开始时间</option>
                <option v-for="(time, j) in times" :key="j" :value="time.ref" :disabled="sameTime(time.ref, m.endRef)">{{ time.label }}</option>
              </select>
            </label>
            <label>结束时间
              <select v-model="m.endRef" aria-label="结束时间">
                <option :value="undefined">选择结束时间</option>
                <option v-for="(time, j) in times" :key="j" :value="time.ref" :disabled="sameTime(time.ref, m.startRef)">{{ time.label }}</option>
              </select>
            </label>
          </div>
          <small v-if="times.length < 2">请先在本工序的普通记录表中添加两个单次填写的日期时间。</small>
          <small v-else>可跨步骤、跨记录表选择。填写起止时间后，系统自动计算相差的分钟数。</small>
        </div>
        <details v-if="!inspection && m.valueType === 'NUMBER'" class="pe-process">
          <summary>工艺标准 <small>{{ processLabel(m) || '选填' }}</small></summary>
          <div class="pe-more">
            <label>工艺目标<input v-model.trim="m.processTarget" maxlength="26" inputmode="decimal" :placeholder="m.unit || '选填'" /></label>
            <label>工艺下限<input v-model.trim="m.processLow" maxlength="26" inputmode="decimal" :placeholder="m.unit || '不限'" /></label>
            <label>工艺上限<input v-model.trim="m.processHigh" maxlength="26" inputmode="decimal" :placeholder="m.unit || '不限'" /></label>
            <small>可单独设置目标或任一界限。超出界限时提醒核对，仍可据实保存。</small>
          </div>
        </details>
        <p v-if="processError(m)" class="pr-error">{{ processError(m) }}</p>
        <div v-if="details === m" class="pe-more">
          <label>指标编码<input :value="m.code" maxlength="64" @change="renameSource(step, form, ($event.target as HTMLInputElement).value.trim(), m)" /></label>
          <label>记录频次
            <select :value="m.mode" :disabled="m.inputType === 'DURATION'"
              @change="setRecordingMode(m, ($event.target as HTMLSelectElement).value as TemplateMetric['mode']); clearMissingTimes(step)">
              <option value="ONCE">单次</option><option value="MULTI">不定时多次</option>
            </select>
          </label>
          <label v-if="!inspection && step.operations.length > 1">所属步骤<select v-model="m.operationCode">
            <option v-for="(op, j) in step.operations" :key="op.code" :value="op.code">{{ j + 1 }} · {{ op.name }}</option>
          </select></label>
          <div class="pr-actions">
            <button class="text-button" :disabled="form.metrics.length >= 200" @click="duplicate(form, m, false)">复制记录项</button>
            <button class="text-button" :disabled="form.metrics.length >= 200" @click="duplicate(form, m, true)">下方插入</button>
          </div>
        </div>
      </div>
    </template>
    <div class="pr-actions">
      <select v-if="forms.length > 1" v-model="formIndex" aria-label="新增记录项目标表" class="pe-target">
        <option v-for="(form, i) in forms" :key="form.code" :value="i">{{ form.name || form.code }}</option>
      </select>
      <button class="text-button" @click="append([''])">＋ 添加记录项</button>
      <button v-if="!inspection" class="text-button" @click="append(['时长'], true)">＋ 添加时长</button>
      <button class="text-button" :aria-expanded="paste" @click="paste = !paste; error = ''">{{ paste ? "取消粘贴" : "从 Excel 粘贴" }}</button>
    </div>
    <div v-if="paste" class="pe-stack">
      <label>每行一个记录项，添加后可调整类型和单位<textarea v-model="bulk" rows="4" placeholder="粘贴一列记录项名称"></textarea></label>
      <div><button class="secondary" @click="append(pastedNames(bulk))">{{ inspection ? "添加到请验表" : "添加到本步骤" }}</button></div>
    </div>
    <p v-if="error" class="pr-error" role="alert">{{ error }}</p>
  </div>
</template>
