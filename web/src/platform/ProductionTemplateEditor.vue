<script setup lang="ts">
import { computed, nextTick, ref, watch } from "vue";
import type { ProductionEquipment } from "./productionApi";
import {
  clearMissingTimes, cloneRecipe, insertOperation, newForm, newMetric, newStep, nextCode, removeOperation,
  renameSource, sameTime, timeChoices, type StepForm, type TemplateStep, type TimeRef,
} from "./productionTemplates";
import { processLabel } from "./productionStandards";
import ProductionOperationFields from "./ProductionOperationFields.vue";
import ProductionTrendOptions from "./ProductionTrendOptions.vue";

const props = defineProps<{ steps: TemplateStep[]; equipment: ProductionEquipment[]; workshop: string }>();
const index = defineModel<number>("index", { required: true });
const page = defineModel<number>("page", { required: true });
const step = computed(() => props.steps[index.value]);
const candidates = computed(() => props.equipment.filter(e => e.enabled && e.workshop === props.workshop));
const available = computed(() => candidates.value.filter(e => !step.value.equipmentIds.includes(e.id)));
const fields = computed(() => step.value?.forms.flatMap(form => form.metrics) || []);
const times = computed(() => timeChoices(step.value));
function timeLabel(ref?: TimeRef) {
  return times.value.find(time => sameTime(time.ref, ref))?.label || "待选择";
}
/** 记录项按本工序步骤归集，避免在长工序中为每行重复扫描全部记录表。 */
const byOperation = computed(() => {
  const groups = new Map<string, typeof fields.value>();
  for (const m of fields.value) {
    if (!groups.has(m.operationCode)) groups.set(m.operationCode, []);
    groups.get(m.operationCode)!.push(m);
  }
  return groups;
});
const copyFull = computed(() => step.value?.forms.some(f =>
  f.metrics.length + f.metrics.filter(m => m.operationCode === expanded.value).length > 200));
const expanded = ref("");
const panel = ref<HTMLElement>();
const previous = ref<{ steps: TemplateStep[]; index: number; expanded: string; page: number }>();
const number = (n: number) => String(n).padStart(2, "0");
// 目录切换后默认打开首步，重复的步骤名称不参与选中判断。
watch(step, () => expanded.value = step.value?.operations[0]?.code || "", { immediate: true, flush: "sync" });

/** 仅记住上次编排前的副本，不回退产品基本信息或已启用版本。 */
function snapshot() {
  previous.value = { steps: cloneRecipe(props.steps), index: index.value, expanded: expanded.value, page: page.value };
}
let beforeInput: typeof previous.value;
function beginEdit(event: FocusEvent) {
  const el = event.target as HTMLElement;
  if (el.matches("input,select,textarea")) beforeInput = { steps: cloneRecipe(props.steps), index: index.value, expanded: expanded.value, page: page.value };
}
// 等目标控件写入 v-model 后再更新撤销按钮，避免渲染时用旧值覆盖首个输入。
function edited() {
  if (beforeInput) previous.value = beforeInput;
  beforeInput = undefined;
}
async function undo() {
  const state = previous.value!;
  props.steps.splice(0, props.steps.length, ...state.steps);
  index.value = state.index;
  page.value = state.page;
  await nextTick();
  expanded.value = state.expanded;
  previous.value = undefined;
}
function equipmentLabel(id: string) {
  const item = candidates.value.find(e => e.id === id);
  return item ? item.code + " · " + item.name + (item.status === "EXAMPLE" ? "（示例）" : "") : "设备不可用";
}
function addEquipment(event: Event) {
  const picker = event.target as HTMLSelectElement;
  if (picker.value) step.value.equipmentIds.push(picker.value);
  picker.value = "";
}
async function insert(at: number, copy = false) {
  snapshot();
  const item = newStep(props.steps);
  if (copy) {
    const { displayNo, stepCode } = item;
    Object.assign(item, cloneRecipe(step.value), { displayNo, stepCode });
  }
  props.steps.splice(at, 0, item);
  index.value = at;
  page.value = 1;
  await nextTick();
  panel.value?.querySelector<HTMLInputElement>(".pe-name")?.focus();
}
function move(offset: number) {
  snapshot();
  const to = index.value + offset;
  const [item] = props.steps.splice(index.value, 1);
  props.steps.splice(to, 0, item);
  index.value = to;
}
function remove() {
  if (!window.confirm("移除这道工序和其中的全部步骤、记录表及设备配置吗？")) return;
  snapshot();
  props.steps.splice(index.value, 1);
  index.value = Math.min(index.value, Math.max(0, props.steps.length - 1));
}
async function addOperation(at: number, copy = false) {
  snapshot();
  expanded.value = insertOperation(step.value, at, copy ? step.value.operations[at - 1] : undefined);
  await nextTick();
  panel.value?.querySelector<HTMLInputElement>(".pe-operation-name")?.focus();
}
function moveOperation(i: number, offset: number) {
  snapshot();
  const list = step.value.operations;
  const [item] = list.splice(i, 1);
  list.splice(i + offset, 0, item);
}
function deleteOperation(i: number) {
  snapshot();
  removeOperation(step.value, i);
}
function addForm(inspection: boolean) {
  snapshot();
  const form = newForm(step.value.forms);
  if (inspection) {
    form.name = "中间请验记录";
    form.testPoints.push({ code: "QC01", name: "中间请验" });
    form.metrics.push(newMetric([], "", "检验结论"));
  } else {
    form.name = "生产记录表 " + form.code;
  }
  step.value.forms.push(form);
}
function removeForm(form: StepForm) {
  if (form.metrics.length && !window.confirm("删除「" + form.name + "」及表内全部记录项吗？")) return;
  snapshot();
  step.value.forms.splice(step.value.forms.indexOf(form), 1);
  clearMissingTimes(step.value);
}
</script>
<template>
  <div class="pe-layout" @focusin="beginEdit" @input="edited">
    <datalist id="pe-projects"><option v-for="p in ['粘度','温度','重量','转速','电导率','粒径','pH','时长']" :key="p" :value="p" /></datalist>
    <aside class="pe-box pe-route">
      <div class="pe-bar"><h3>工艺路线</h3><small>{{ steps.length }} 道工序</small></div>
      <nav aria-label="生产工序列表">
        <button v-for="(item, i) in steps" :key="i" :aria-current="i === index ? 'step' : undefined" @click="index = i">
          <span>{{ item.displayNo || number(i + 1) }}</span>
          <strong>{{ item.name || '未命名工序' }}</strong>
          <small>{{ item.operations.length ? item.operations.length + ' 步' : page === 3 ? '—' : '待编排' }}</small>
        </button>
      </nav>
      <button v-if="page !== 3" class="pe-add" :disabled="steps.length >= 100" @click="insert(steps.length)">＋ 添加工序</button>
    </aside>
    <div ref="panel" class="pe-stack">
      <section v-if="!step" class="pe-box pe-empty">
        <h2>暂无生产工序</h2>
        <p v-if="page !== 3">从左侧添加工序，再为每道工序编排操作步骤。</p>
      </section>
      <section v-else-if="page === 1" :key="'route'+index" class="pe-box pe-stack">
        <div class="pe-bar">
          <h2>{{ step.name || "新工序" }}</h2>
          <div class="pr-actions">
            <button class="text-button" :disabled="!index" @click="move(-1)">上移</button>
            <button class="text-button" :disabled="index === steps.length - 1" @click="move(1)">下移</button>
            <button class="text-button" :disabled="steps.length >= 100" @click="insert(index+1)">下方插入</button>
            <button class="text-button" :disabled="steps.length >= 100" @click="insert(index+1,true)">复制工序</button>
            <button class="text-button pe-remove" @click="remove">移除工序</button>
          </div>
        </div>
        <div class="pe-triple">
          <label>工序名称<input v-model.trim="step.name" class="pe-name" required maxlength="120" placeholder="如溶糖、乳化" /></label>
          <label>工序编号<input v-model.trim="step.displayNo" maxlength="20" /></label>
          <label>工序编码<input v-model.trim="step.stepCode" maxlength="64" /></label>
        </div>
        <p class="pe-hint">调序后保留原编号和编码，同名工序可通过编号区分。</p>
        <label>参数及单位说明<input v-model.trim="step.parameters" maxlength="1500" placeholder="选填，保留原工艺说明" /></label>
        <label>候选设备 · {{ workshop }}
          <select @change="addEquipment" :disabled="!available.length">
            <option value="">{{ available.length ? "添加候选设备，建批后按实际使用情况选择" : "暂无其他可选设备" }}</option>
            <option v-for="e in available" :key="e.id" :value="e.id">{{ equipmentLabel(e.id) }}</option>
          </select>
        </label>
        <div v-if="step.equipmentIds.length" class="pr-actions">
          <button v-for="(id, i) in step.equipmentIds" :key="id" class="secondary" :aria-label="'移除 ' + equipmentLabel(id)" @click="snapshot(); step.equipmentIds.splice(i, 1)">{{ equipmentLabel(id) }} ×</button>
        </div>
        <details class="pe-forms">
          <summary>记录表与请验点 · {{ step.forms.length }} 张表</summary>
          <p class="pe-hint">首个记录项会自动创建记录表。需要分表或中间请验时可在此添加。</p>
          <section v-for="(form, i) in step.forms" :key="i" class="pe-stack pe-line-form">
            <div class="pe-more">
              <label>记录表名称<input v-model.trim="form.name" maxlength="120" /></label>
              <label>表单编码<input :value="form.code" maxlength="64" @change="renameSource(step, form, ($event.target as HTMLInputElement).value.trim())" /></label>
              <button class="text-button pe-remove" @click="removeForm(form)">移除表单</button>
            </div>
            <template v-if="form.testPoints.length">
              <div v-for="(point, j) in form.testPoints" :key="j" class="pe-more">
                <label>请验点名称<input v-model.trim="point.name" maxlength="120" /></label>
                <label>请验点编码<input v-model.trim="point.code" maxlength="64" /></label>
                <button class="text-button" :disabled="form.testPoints.length === 1" @click="snapshot(); form.testPoints.splice(j, 1)">移除请验点</button>
              </div>
              <div><button class="text-button" :disabled="form.testPoints.length >= 50" @click="snapshot(); form.testPoints.push({code: nextCode('QC', form.testPoints.map(p => p.code)), name: ''})">＋ 添加请验点</button></div>
              <ProductionOperationFields :step="step" :inspection="form" @snapshot="snapshot" />
            </template>
            <p v-else class="pe-hint">{{ form.metrics.length }} 个记录项 · 在步骤编排中维护</p>
          </section>
          <div class="pr-actions">
            <button class="text-button" :disabled="step.forms.length >= 50" @click="addForm(false)">＋ 添加记录表</button>
            <button class="text-button" :disabled="step.forms.length >= 50" @click="addForm(true)">＋ 添加请验表</button>
          </div>
        </details>
        <div><button class="primary" @click="page = 2">编排详细步骤 →</button></div>
      </section>
      <section v-else-if="step" :key="'ops'+index" class="pe-box pe-stack">
        <div class="pe-bar">
          <div class="pr-actions"><h2>{{ step.name || "未命名工序" }}</h2>
            <span class="pe-hint">{{ step.operations.length }} 个步骤 · {{ fields.length }} 个记录项</span>
          </div>
          <div v-if="page !== 3" class="pr-actions">
            <button class="text-button" @click="page = 1">调整工序</button>
            <button class="primary" :disabled="step.operations.length >= 500" @click="addOperation(step.operations.length)">＋ 新增步骤</button>
          </div>
          <small v-else>工序编码 {{ step.stepCode }}</small>
        </div>
        <ProductionTrendOptions :step="step" :preview="page === 3" @snapshot="snapshot" />
        <template v-if="page === 3">
          <p v-if="step.parameters" class="pe-hint">{{ step.parameters }}</p>
          <p v-if="step.equipmentIds.length" class="pe-hint">候选设备 · {{ step.equipmentIds.map(equipmentLabel).join("、") }}</p>
          <section v-for="(op, i) in step.operations" :key="op.code" class="pe-preview">
            <div class="pr-actions"><span class="pe-num">{{ number(i + 1) }}</span><h3>{{ op.name || "未命名步骤" }}</h3></div>
            <p v-if="op.note" class="pe-hint">{{ op.note }}</p>
            <div class="pe-pair">
              <label v-for="(m, j) in byOperation.get(op.code)" :key="j">
                <span>{{ m.name || "未命名记录项" }} {{ m.unit ? "（" + m.unit + "）" : "" }}<b v-if="m.required"> *</b>{{ m.mode === 'MULTI' ? ' · 可多次记录' : '' }}</span>
                <span v-if="m.inputType === 'DURATION'" class="pe-duration pe-hint">
                  <strong>自动计算时长</strong>
                  <span>开始 · {{ timeLabel(m.startRef) }}</span>
                  <span>结束 · {{ timeLabel(m.endRef) }}</span>
                </span>
                <input v-else disabled :placeholder="m.inputType === 'DATETIME' ? '年/月/日 时:分' : m.inputType === 'NUMBER' ? '请输入数值' : '请输入文本'" />
                <small v-if="processLabel(m)">工艺标准 · {{ processLabel(m) }}</small>
              </label>
            </div>
          </section>
          <details v-if="step.forms.length" class="pe-forms" :open="!step.operations.length || step.forms.some(f => f.testPoints.length)">
            <summary>记录表与请验点 · {{ step.forms.length }} 张表</summary>
            <section v-for="form in step.forms" :key="form.code" class="pe-line-form">
              <strong>{{ form.code }} · {{ form.name }}</strong>
              <p v-for="p in form.testPoints" :key="p.code">请验点 · {{ p.code }} · {{ p.name }}</p>
              <div v-for="m in form.metrics" :key="m.code" class="pe-bar">
                <span>{{ m.code }} · {{ m.name }}</span>
                <small>{{ m.inputType === 'DURATION' ? '自动计算' : m.inputType === 'NUMBER' ? '数值' : m.inputType === 'DATETIME' ? '日期时间' : '文本' }} {{ m.unit }} {{ m.project }} · {{ m.mode === 'ONCE' ? '单次' : '可多次' }}{{ m.required ? ' · 必填' : '' }}</small>
              </div>
            </section>
          </details>
        </template>
        <template v-else>
          <div v-if="!step.operations.length" class="pe-empty">点击“新增步骤”，按先后顺序填写操作说明和记录项。</div>
          <section v-for="(op, i) in step.operations" :key="op.code" class="pe-op" :class="{ 'is-open': expanded === op.code }">
            <div class="pe-op-head">
              <button class="pe-fold" :aria-expanded="expanded === op.code" @click="expanded = expanded === op.code ? '' : op.code">
                <span class="pe-num">{{ number(i + 1) }}</span>
                <span class="pe-desc"><strong>{{ op.name || '未命名步骤' }}</strong>
                  <small>{{ byOperation.get(op.code)?.map(f => f.name).filter(Boolean).join('、') || op.note || '待填写说明或记录项' }}</small>
                </span>
                <small>{{ byOperation.get(op.code)?.length || 0 }} 项</small>
                <span aria-hidden="true">{{ expanded === op.code ? '⌃' : '⌄' }}</span>
              </button>
              <div class="pe-tools">
                <button aria-label="上移步骤" :disabled="!i" @click="moveOperation(i, -1)">↑</button>
                <button aria-label="下移步骤" :disabled="i === step.operations.length - 1" @click="moveOperation(i, 1)">↓</button>
                <button class="pe-remove" aria-label="删除步骤" @click="deleteOperation(i)">×</button>
              </div>
            </div>
            <div v-if="expanded === op.code" class="pe-op-content pe-stack">
              <div class="pe-pair">
                <label>步骤名称<input v-model.trim="op.name" maxlength="120" class="pe-operation-name" placeholder="填写步骤名称" /></label>
                <label>操作说明<input v-model.trim="op.note" maxlength="1500" placeholder="填写操作要求或注意事项" /></label>
              </div>
              <ProductionOperationFields :step="step" :operation="op.code" @snapshot="snapshot" />
              <div class="pe-bar pe-bottom">
                <button class="text-button" :disabled="step.operations.length >= 500" @click="addOperation(i+1)">＋ 在下方插入步骤</button>
                <div class="pr-actions">
                  <small v-if="copyFull">复制后单表会超过 200 项</small>
                  <button class="text-button" :disabled="step.operations.length >= 500 || copyFull" @click="addOperation(i+1,true)">复制步骤</button>
                  <button class="secondary" @click="expanded = ''">收起</button>
                </div>
              </div>
            </div>
          </section>
        </template>
      </section>
      <div v-if="page !== 3" class="pe-bar">
        <small>每个步骤至少填写操作说明或配置一个记录项。</small>
        <button class="text-button" :disabled="!previous" @click="undo">↶ 撤销上次修改</button>
      </div>
    </div>
  </div>
</template>
