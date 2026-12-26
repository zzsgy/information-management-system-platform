<script setup lang="ts">
import { computed, ref } from "vue";
import type { ProductionEquipment } from "./productionApi";
import { newStep, newForm, newMetric, nextCode, type TemplateStep } from "./productionTemplates";

const props = defineProps<{ steps: TemplateStep[]; equipment: ProductionEquipment[]; workshop: string; preview?: boolean }>();
const index = ref(0);
const step = computed(() => props.steps[index.value]);
const candidates = computed(() => props.equipment.filter(e => e.enabled && e.workshop === props.workshop));
const available = computed(() => candidates.value.filter(e => !step.value.equipmentIds.includes(e.id)));
function equipmentLabel(id: string) {
  const item = candidates.value.find(e => e.id === id);
  return item ? item.code + " · " + item.name + (item.status === "EXAMPLE" ? "（示例）" : "") : "设备不可用，请重新选择";
}
function addEquipment(event: Event) {
  const picker = event.target as HTMLSelectElement;
  if (picker.value) step.value.equipmentIds.push(picker.value);
  picker.value = "";
}
function insert() {
  const at = props.steps.length ? index.value + 1 : 0;
  props.steps.splice(at, 0, newStep(props.steps));
  index.value = at;
}
function move(offset: number) {
  const from = index.value;
  const [item] = props.steps.splice(from, 1);
  index.value = from + offset;
  props.steps.splice(index.value, 0, item);
}
function remove() {
  props.steps.splice(index.value, 1);
  index.value = Math.min(index.value, Math.max(0, props.steps.length - 1));
}
</script>
<template>
  <div class="pr-span pr-template">
    <div class="pr-actions">
      <h3>车间生产工序 · {{ steps.length }} 步</h3>
      <small class="muted">{{ workshop }} · {{ preview ? "按生产顺序查看" : "调序保留原步骤号和编码，保存后仅新批次使用新版本。" }}</small>
    </div>
    <div class="pr-template-layout">
      <div class="pr-step-list" aria-label="生产工序列表">
        <button v-for="(item, i) in steps" :key="i" type="button" :aria-current="i === index ? 'step' : undefined" @click="index = i">
          <span>{{ item.displayNo || "—" }}</span><strong>{{ item.name || "未命名工序" }}</strong><small>{{ item.forms.length }} 表</small>
        </button>
        <button v-if="!steps.length && !preview" class="text-button" type="button" @click="insert">添加工序</button>
      </div>
      <div v-if="step" :key="index" class="pr-step-fields">
        <div class="pr-template-head">
          <strong>步骤 {{ step.displayNo || "—" }} · {{ step.name || "新工序" }}</strong>
          <div v-if="!preview" class="pr-actions">
            <button type="button" class="text-button" :disabled="!index" @click="move(-1)">上移</button>
            <button type="button" class="text-button" :disabled="index === steps.length - 1" @click="move(1)">下移</button>
            <button type="button" class="text-button" @click="insert">下方插入</button>
            <button type="button" class="text-button" @click="remove">移除工序</button>
          </div>
        </div>
        <template v-if="preview">
          <p class="muted">工序编码 {{ step.stepCode }}</p>
          <p v-if="step.parameters">{{ step.parameters }}</p>
          <p>候选设备 · {{ step.equipmentIds.map(equipmentLabel).join("、") || "未指定" }}</p>
        </template>
        <template v-else>
          <div class="pr-step-grid">
            <label>步骤号<input v-model.trim="step.displayNo" required maxlength="20" /></label>
            <label>工序编码<input v-model.trim="step.stepCode" required maxlength="64" /></label>
            <label>工序名称<input v-model.trim="step.name" required maxlength="120" /></label>
          </div>
          <label>参数及单位说明<input v-model.trim="step.parameters" maxlength="1500" placeholder="可选，保留原工艺说明" /></label>
          <label>候选设备 · {{ workshop }}
            <select @change="addEquipment" :disabled="!available.length">
              <option value="">{{ available.length ? "添加可选设备，实际使用时选一台" : "暂无其他可选设备" }}</option>
              <option v-for="e in available" :key="e.id" :value="e.id">{{ equipmentLabel(e.id) }}</option>
            </select>
          </label>
          <div v-if="step.equipmentIds.length" class="pr-actions">
            <button v-for="(id, i) in step.equipmentIds" :key="id" class="secondary" type="button"
              :aria-label="'移除 ' + equipmentLabel(id)" @click="step.equipmentIds.splice(i, 1)">{{ equipmentLabel(id) }} ×</button>
          </div>
        </template>
        <div class="pr-template-head">
          <strong>记录表 · {{ step.forms.length }}</strong>
          <button v-if="!preview" type="button" class="secondary" @click="step.forms.push(newForm(step.forms))">添加记录表</button>
        </div>
        <p v-if="!step.forms.length" class="muted">本工序尚未配置记录表。</p>
        <section v-for="(form, i) in step.forms" :key="i" class="pr-step-form">
          <template v-if="preview">
            <strong>{{ form.code }} · {{ form.name }}</strong>
            <div v-for="m in form.metrics" :key="m.code" class="pr-template-head">
              <span>{{ m.code }} · {{ m.name }}</span>
              <span>{{ m.valueType === "NUMBER" ? "数值" : "文本" }} {{ m.unit }} · {{ m.mode === "ONCE" ? "单次" : "不定时多次" }}</span>
            </div>
            <div v-for="p in form.testPoints" :key="p.code">请验点 · {{ p.code }} · {{ p.name }}</div>
          </template>
          <template v-else>
            <div class="pr-step-grid pr-code-name">
              <label>表单编码<input v-model.trim="form.code" required maxlength="64" /></label>
              <label>记录表名称<input v-model.trim="form.name" required maxlength="120" /></label>
              <button type="button" class="text-button" @click="step.forms.splice(i, 1)">移除表单</button>
            </div>
            <div v-for="(m, j) in form.metrics" :key="j" class="pr-metric-grid">
              <label>指标编码<input v-model.trim="m.code" required maxlength="64" /></label>
              <label>指标名称<input v-model.trim="m.name" required maxlength="120" /></label>
              <label>类型<select v-model="m.valueType"><option value="NUMBER">数值</option><option value="TEXT">文本</option></select></label>
              <label>单位<input v-model.trim="m.unit" maxlength="40" placeholder="可空" /></label>
              <label>记录频次<select v-model="m.mode"><option value="ONCE">单次</option><option value="MULTI">不定时多次</option></select></label>
              <button type="button" class="text-button" :disabled="form.metrics.length === 1" @click="form.metrics.splice(j, 1)">移除指标</button>
            </div>
            <div v-for="(point, j) in form.testPoints" :key="j" class="pr-step-grid pr-code-name">
              <label>请验点编码<input v-model.trim="point.code" maxlength="64" required /></label>
              <label>请验点名称<input v-model.trim="point.name" maxlength="120" required /></label>
              <button type="button" class="text-button" @click="form.testPoints.splice(j, 1)">移除请验点</button>
            </div>
            <div class="pr-actions">
              <button class="text-button" type="button" @click="form.metrics.push(newMetric(form.metrics))">添加指标</button>
              <button class="text-button" type="button"
                @click="form.testPoints.push({code: nextCode('QC', form.testPoints.map(p => p.code)), name: ''})">添加请验点</button>
            </div>
          </template>
        </section>
      </div>
    </div>
  </div>
</template>
