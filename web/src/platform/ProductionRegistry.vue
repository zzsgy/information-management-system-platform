<script setup lang="ts">
import { computed, nextTick, ref, watch } from "vue";
import ProductionTemplateEditor from "./ProductionTemplateEditor.vue";
import { loadTemplate, newStep, samples, sampleSteps, type TemplateStep } from "./productionTemplates";
import { profile } from "./api";
import {
  productionWriter,
  type ProductionCatalog,
  type ProductionEquipment,
  type ProductionOverview,
  type ProductionProduct,
} from "./productionApi";

const props = defineProps<{
  view: "products" | "batches";
  data: ProductionOverview;
  catalog: ProductionCatalog;
  equipment: ProductionEquipment[];
}>();
const emit = defineEmits<{ saved: [batch?: string] }>();
const productId = ref(""),
  name = ref(""),
  owner = ref(""),
  template = ref(""),
  editVersion = ref(0);
const steps = ref<TemplateStep[]>([]);
const sample = ref(false), preview = ref(false);
const route = computed(() => props.data.routes.find(r => r.code === template.value));
const panel = ref<HTMLElement>();
const batchProduct = ref(""),
  batchNo = ref(""),
  quantity = ref(""),
  unit = ref(""),
  procedureNo = ref(""),
  procedureVersion = ref(""),
  recordNo = ref("");
const author = ref(""),
  approver = ref(""),
  reviewer = ref("");
const materials = ref([{ name: "", quantity: "", unit: "" }]);
const batchProducts = computed(() => props.data.canManage ? props.catalog.products :
  props.catalog.products.filter(p => props.data.createWorkshops?.includes(p.workshop)));
const selected = computed(() =>
  batchProducts.value.find((p) => p.id === batchProduct.value),
);
const open = ref(false),
  busy = ref(false),
  error = ref(""),
  message = ref("");
const write = productionWriter();
function loadSteps() {
  const list: TemplateStep[] = [];
  for (const node of route.value?.nodes || []) {
    if (node.stage === "prod") list.push({ ...newStep(list, node.name), parameters: node.parameters || "" });
  }
  steps.value = list;
  sample.value = false;
}
async function edit(product?: ProductionProduct, readOnly = false, example?: typeof samples[number]) {
  error.value = "";
  message.value = "";
  busy.value = true;
  try {
    const saved = product && await loadTemplate(product.routeCode, readOnly);
    productId.value = product?.id || "";
    editVersion.value = product?.version || 0;
    name.value = product?.name || (example ? example.name + "（模拟）" : "");
    owner.value = product?.ownerId || profile.value?.user.id || "";
    template.value = product?.templateCode || example?.template || props.data.routes[0]?.code || "";
    sample.value = !!example;
    preview.value = readOnly;
    if (saved) steps.value = saved;
    else if (example) steps.value = sampleSteps(example.template);
    else loadSteps();
    open.value = true;
    await nextTick();
    panel.value?.scrollIntoView({ block: "start" });
  } catch (failure) {
    error.value = (failure as Error).message;
  } finally {
    busy.value = false;
  }
}
watch(
  () => props.view,
  () => {
    open.value = false;
    error.value = "";
    message.value = "";
  },
);
async function save() {
  busy.value = true;
  error.value = "";
  message.value = "";
  try {
    if (props.view === "products") {
      await write(
        "/products" + (productId.value ? "/" + productId.value : ""),
        productId.value ? "PUT" : "POST",
        {
          name: name.value,
          template: template.value,
          ownerId: owner.value,
          steps: steps.value,
          version: editVersion.value,
        },
      );
      open.value = false;
      message.value = "产品工艺已保存。";
      emit("saved");
    } else {
      if (!selected.value) throw Error("请选择已登记产品");
      const result = await write<{ id: string }>("/batches", "POST", {
        productId: selected.value.id,
        productVersion: selected.value.version,
        batchNo: batchNo.value,
        quantity: quantity.value,
        unit: unit.value,
        procedureNo: procedureNo.value,
        procedureVersion: procedureVersion.value,
        recordNo: recordNo.value,
        author: author.value,
        approver: approver.value,
        reviewer: reviewer.value,
        materials: materials.value,
      });
      message.value = "批次已建立。";
      open.value = false;
      batchNo.value = "";
      materials.value = [{ name: "", quantity: "", unit: "" }];
      emit("saved", result.id);
    }
  } catch (e) {
    error.value = (e as Error).message;
  } finally {
    busy.value = false;
  }
}
</script>
<template>
  <section ref="panel" class="pr-card pr-form pr-registry">
    <header>
      <h2>{{ view === "products" ? (data.canRegister ? "产品登记" : "产品目录") : "批次管理" }}</h2>
      <button
        v-if="view === 'products' ? data.canRegister || open : data.canManage || data.createWorkshops?.length"
        class="primary" :disabled="busy"
        @click="
          open ? (open = false) : view === 'products' ? edit() : (open = true)
        "
      >
        {{ open ? (preview ? "返回产品列表" : "收起") : view === "products" ? "新建产品" : "新建批次" }}
      </button>
    </header>
    <p v-if="message" role="status">{{ message }}</p>
    <div v-if="view === 'products' && data.canRegister && !open" class="pr-actions">
      <small class="muted">从 B33 样单新建</small>
      <button v-for="item in samples" :key="item.template" type="button" class="secondary" :disabled="busy"
        @click="edit(undefined, false, item)">{{ item.name }} · 模拟</button>
    </div>
    <p v-if="!open && error" class="pr-error" role="alert">{{ error }}</p>
    <template v-if="open && preview">
      <strong>{{ name }} · 工艺版本 {{ editVersion }}</strong>
      <ProductionTemplateEditor :steps="steps" :workshop="route?.workshop || ''" :equipment="equipment" preview />
    </template>
    <form v-else-if="open" @submit.prevent="save">
      <fieldset class="pr-fieldset" :disabled="busy">
        <template v-if="view === 'products'">
          <label
            >产品名称<input v-model.trim="name" required maxlength="120"
          /></label>
          <label
            >车间及工艺方向<select
              v-model="template"
              @change="loadSteps"
            >
              <option v-for="r in data.routes" :key="r.code" :value="r.code">
                {{ r.name.startsWith(r.workshop) ? r.name : r.workshop + " · " + r.name }}
              </option>
            </select></label
          >
          <label
            >产品生产负责人<select v-model="owner" required>
              <option value="">请选择</option>
              <option v-for="u in catalog.people" :key="u.id" :value="u.id">
                {{ u.name }} · {{ u.employeeNo }}
              </option>
            </select></label
          >
          <p v-if="sample" class="muted pr-span">模拟草稿仅供核对。指标、单位和频次为示例，设备待选。
            <span v-if="template === samples[0].template">样单未明确溶糖、乳化的步骤号，已标为待核，未补造第 03 步。</span>
          </p>
          <ProductionTemplateEditor :key="template" :steps="steps" :equipment="equipment" :workshop="route?.workshop || ''" />
        </template>
        <template v-else>
          <label
            >已登记产品<select v-model="batchProduct" required>
              <option value="">选择产品</option>
              <option v-for="p in batchProducts" :key="p.id" :value="p.id">
                {{ p.name }} · {{ p.workshop }}
              </option>
            </select></label
          >
          <label
            >生产批号<input required maxlength="120" v-model.trim="batchNo"
          /></label>
          <label
            >生产批量<input
              required
              type="number"
              min="0.00000001"
              step="any"
              v-model="quantity"
          /></label>
          <label
            >批量单位<input
              required
              v-model.trim="unit"
              placeholder="如 kg、L"
              maxlength="24"
          /></label>
          <label
            >执行工艺规程编号<input
              required
              v-model.trim="procedureNo" /></label
          ><label
            >规程版本号<input required v-model.trim="procedureVersion"
          /></label>
          <label
            >执行批生产记录编号<input required v-model.trim="recordNo"
          /></label>
          <label>制定人<input required v-model.trim="author" /></label
          ><label>批准人<input required v-model.trim="approver" /></label
          ><label>QA 审核人<input required v-model.trim="reviewer" /></label>
          <div class="pr-span">
            <h3>本批申领物料</h3>
            <div v-for="(m, i) in materials" :key="i" class="pr-entry-row">
              <label>物料名称<input required v-model.trim="m.name" /></label>
              <label
                >计划数量<input
                  required
                  type="number"
                  min="0.00000001"
                  step="any"
                  v-model="m.quantity"
              /></label>
              <label>单位<input required v-model.trim="m.unit" /></label>
              <button
                type="button"
                class="text-button"
                :disabled="materials.length === 1"
                @click="materials.splice(i, 1)"
              >
                移除
              </button>
            </div>
            <button
              type="button"
              class="secondary"
              @click="materials.push({ name: '', quantity: '', unit: '' })"
            >
              添加物料
            </button>
          </div>
        </template>
        <p v-if="error" class="pr-error pr-span" role="alert">{{ error }}</p>
        <div class="pr-span">
          <button class="primary" type="submit">
            {{
              busy ? "保存中…" : view === "products" ? "保存产品" : "建立批次"
            }}
          </button>
        </div>
      </fieldset>
    </form>
    <template v-if="view === 'products' && !open"
      ><p v-if="!catalog.products.length">尚无已登记产品。</p>
      <article v-for="p in catalog.products" :key="p.id" class="pr-record">
        <div>
          <strong>{{ p.name }}</strong
          ><button v-if="data.canRegister" class="text-button" :disabled="busy" @click="edit(p)">
            编辑产品
          </button>
        </div>
        <small
          >{{ p.workshop }} ·
          {{ data.routes.find((r) => r.code === p.templateCode)?.name }} ·
          负责人 {{ p.owner }} · 工艺版本 {{ p.version }}</small
        >
        <button type="button" class="text-button" :disabled="busy" @click="edit(p, true)">查看产品工序和参数</button>
      </article>
    </template>
  </section>
</template>
