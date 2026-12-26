<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { profile } from "./api";
import {
  productionWriter,
  type ProductionCatalog,
  type ProductionOverview,
  type ProductionProduct,
} from "./productionApi";

const props = defineProps<{
  view: "products" | "batches";
  data: ProductionOverview;
  catalog: ProductionCatalog;
}>();
const emit = defineEmits<{ saved: [batch?: string] }>();
const productId = ref(""),
  name = ref(""),
  owner = ref(""),
  template = ref(""),
  editVersion = ref(0);
const steps = ref<{ name: string; parameters: string }[]>([]);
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
function loadSteps(code: string) {
  const route = [...props.data.routes, ...(props.data.versions || [])].find(
    (r) => r.code === code,
  );
  steps.value = (route?.nodes || [])
    .filter((n) => n.stage === "prod")
    .map((n) => ({ name: n.name, parameters: n.parameters || "" }));
}
function edit(product?: ProductionProduct) {
  productId.value = product?.id || "";
  editVersion.value = product?.version || 0;
  name.value = product?.name || "";
  owner.value = product?.ownerId || profile.value?.user.id || "";
  template.value = product?.templateCode || props.data.routes[0]?.code || "";
  loadSteps(product?.routeCode || template.value);
  open.value = true;
  error.value = "";
  message.value = "";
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
  <section class="pr-card pr-form">
    <header>
      <h2>{{ view === "products" ? "产品登记" : "批次管理" }}</h2>
      <button
        v-if="view === 'products' ? data.canRegister : data.canManage || data.createWorkshops?.length"
        class="primary"
        @click="
          open ? (open = false) : view === 'products' ? edit() : (open = true)
        "
      >
        {{ open ? "收起" : view === "products" ? "新建产品" : "新建批次" }}
      </button>
    </header>
    <p v-if="message" role="status">{{ message }}</p>
    <form v-if="open" @submit.prevent="save">
      <fieldset class="pr-fieldset" :disabled="busy">
        <template v-if="view === 'products'">
          <label
            >产品名称<input v-model.trim="name" required maxlength="120"
          /></label>
          <label
            >车间及工艺方向<select
              v-model="template"
              @change="loadSteps(template)"
            >
              <option v-for="r in data.routes" :key="r.code" :value="r.code">
                {{ r.workshop }} · {{ r.name }}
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
          <div class="pr-span">
            <h3>车间生产工序</h3>
            <div v-for="(s, i) in steps" :key="i" class="pr-entry-row">
              <label
                >第 {{ i + 1 }} 道工序<input
                  required
                  v-model.trim="s.name"
                  maxlength="120"
              /></label>
              <label
                >参数及单位<input v-model.trim="s.parameters" maxlength="1500"
              /></label>
              <button
                type="button"
                class="secondary"
                @click="steps.splice(i + 1, 0, { name: '', parameters: '' })"
              >
                下方插入
              </button>
              <button
                type="button"
                class="text-button"
                @click="steps.splice(i, 1)"
              >
                移除
              </button>
            </div>
            <button
              v-if="!steps.length"
              type="button"
              class="secondary"
              @click="steps.push({ name: '', parameters: '' })"
            >
              添加工序
            </button>
          </div>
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
    <template v-if="view === 'products'"
      ><p v-if="!catalog.products.length">尚无已登记产品。</p>
      <article v-for="p in catalog.products" :key="p.id" class="pr-record">
        <div>
          <strong>{{ p.name }}</strong
          ><button v-if="data.canRegister" class="text-button" @click="edit(p)">
            编辑产品
          </button>
        </div>
        <small
          >{{ p.workshop }} ·
          {{ data.routes.find((r) => r.code === p.templateCode)?.name }} ·
          负责人 {{ p.owner }} · 工艺版本 {{ p.version }}</small
        >
        <details>
          <summary>查看产品工序和参数</summary>
          <ol>
            <li
              v-for="s in data.versions
                ?.find((r) => r.code === p.routeCode)
                ?.nodes.filter((n) => n.stage === 'prod')"
              :key="s.key"
            >
              {{ s.name }} {{ s.parameters }}
            </li>
          </ol>
        </details>
      </article>
    </template>
  </section>
</template>
