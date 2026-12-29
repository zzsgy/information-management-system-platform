<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from "vue";
import { api, profile } from "./api";
import { productionWriter, type ProductionCatalog, type ProductionEquipment, type ProductionOverview, type ProductionProduct } from "./productionApi";
import { cloneRecipe, incompleteStep, loadTemplate, newStep, samples, sampleSteps, sugarExample, type ProductDraft, type ProductRecipe } from "./productionTemplates";
import ProductionTemplateEditor from "./ProductionTemplateEditor.vue";

const props = defineProps<{
  data: ProductionOverview;
  catalog: ProductionCatalog;
  equipment: ProductionEquipment[];
  readOnly: boolean;
}>();
const emit = defineEmits<{ saved: [] }>();
const write = productionWriter();
const ownOnly = computed(() => !props.data.canRegister && !props.readOnly && !props.data.canManage);
const title = computed(() => props.data.canRegister ? "产品登记" : ownOnly.value ? "我的工艺" : "产品目录");
const products = computed(() => ownOnly.value ? props.catalog.products.filter(p => p.canEdit) : props.catalog.products);
const drafts = ref<ProductDraft[]>([]);
const busy = ref(false), error = ref(""), notice = ref(""), draftError = ref("");
// 正式版本和暂存版本分别核对，尚未登记的新产品没有 productId。
const recipe = ref<ProductRecipe>();
const productId = ref<string | null>(null), draft = ref<ProductDraft>();
const viewing = ref(false), saved = ref(""), example = ref(false);
const pages = ["基本信息", "工艺路线", "步骤编排", "中控填报预览"];
const page = ref(0), selected = ref(0);
const base = computed(() => props.data.routes.find(r => r.code === recipe.value?.template));
const dirty = computed(() => !!recipe.value && !viewing.value && JSON.stringify(recipe.value) !== saved.value);
const missing = computed(() => recipe.value?.steps.findIndex(s => incompleteStep(s)) ?? -1);
const person = computed(() => props.catalog.people.find(p => p.id === recipe.value?.ownerId));
const owner = computed(() => person.value?.name
  || (recipe.value?.ownerId === profile.value?.user.id ? profile.value?.user.name : products.value.find(p => p.id === productId.value)?.owner));
const ownerWarning = computed(() => {
  if (person.value?.ownerAccess === "NONE") return "此账号目前无法维护生产工艺，请重新选择负责人或核对生产查看权限。";
  if (person.value?.ownerAccess === "VIEW" || (!props.data.canRegister && !props.data.canSubmit && !viewing.value))
    return "负责人可以编排工艺。建批前请确认已授予负责人生产填报权限，否则无法办理生产指令。";
  return "";
});
const status = computed(() => viewing.value ? "已启用 · V" + recipe.value!.version
  : dirty.value ? "未保存" : draft.value ? "草稿已保存" : example.value ? "示例草稿" : "编辑中");

/** 目录仅含生效版本，草稿从本人有权编辑的独立列表读取。 */
async function loadDrafts() {
  if (!props.data.canEditProducts) return;
  draftError.value = "";
  try {
    drafts.value = (await api<{ items: ProductDraft[] }>("/production/product-drafts")).items;
  } catch (e) {
    draftError.value = (e as Error).message;
  }
}
function beforeUnload(event: BeforeUnloadEvent) {
  if (dirty.value) {
    event.preventDefault();
    event.returnValue = "";
  }
}
/** 列表返回和工作台切页使用同一提示，保存中的工艺仍留在当前页。 */
function canLeave() {
  return !recipe.value || (!busy.value && (!dirty.value || window.confirm("工艺修改尚未保存，确定离开吗？")));
}
defineExpose({ canLeave });
onMounted(() => {
  window.addEventListener("beforeunload", beforeUnload);
  void loadDrafts();
});
onBeforeUnmount(() => window.removeEventListener("beforeunload", beforeUnload));

function routeTitle(code: string) {
  const route = props.data.routes.find(r => r.code === code);
  if (!route) return code;
  return route.name.startsWith(route.workshop) ? route.name : route.workshop + " · " + route.name;
}

/** 编辑从副本开始，返回列表时不会把未保存的修改带入草稿。 */
function open(body: ProductRecipe, id: string | null, at: number, existing?: ProductDraft, preview = false, sample = false) {
  error.value = notice.value = "";
  productId.value = id;
  draft.value = existing;
  viewing.value = preview;
  example.value = sample;
  page.value = at;
  selected.value = 0;
  recipe.value = body;
  saved.value = JSON.stringify(body);
}
function create(sample?: typeof samples[number] | "sugar") {
  const sugar = sample === "sugar";
  const source = sugar ? { name: "MaXtar 35 HPR", template: "B33_WHITE_V1" } : sample;
  open({
    name: source ? source.name + "（模拟）" : "", specification: "", ownerId: profile.value?.user.id || "",
    template: source?.template || props.data.routes[0]?.code || "", version: 0,
    steps: sugar ? sugarExample() : source ? sampleSteps(source.template) : [],
  }, null, source ? 2 : 0, undefined, false, !!source);
}
function resume(item: ProductDraft) {
  open(cloneRecipe(item.body), item.productId, item.body.steps.length ? 2 : 1, item);
}
async function edit(product: ProductionProduct, mode: "view" | "edit" | "copy") {
  busy.value = true;
  try {
    const copy = mode === "copy", preview = mode === "view";
    const steps = await loadTemplate(product.routeCode, preview);
    open({
      name: copy ? "" : product.name, specification: product.specification || "", template: product.templateCode,
      ownerId: product.ownerId, version: copy ? 0 : product.version, steps,
    }, copy ? null : product.id, preview ? 3 : copy ? 0 : 2, undefined, preview);
  } catch (e) {
    error.value = (e as Error).message;
  } finally {
    busy.value = false;
  }
}
function close() {
  if (!canLeave()) return;
  recipe.value = undefined;
  error.value = notice.value = "";
}

/** 切换基础路线只更换公共节点，不覆盖负责人已经编排的生产工序。 */
function changeBase(event: Event) {
  const picker = event.target as HTMLSelectElement;
  const body = recipe.value!;
  const next = props.data.routes.find(r => r.code === picker.value)!;
  if (next.workshop !== base.value?.workshop && body.steps.some(s => s.equipmentIds.length)) {
    if (!window.confirm("更换车间会移除原车间的候选设备，保留所有工序和步骤。确定更换吗？")) {
      picker.value = body.template;
      return;
    }
    body.steps.forEach(s => s.equipmentIds = []);
  }
  body.template = next.code;
}
function importRoute() {
  const steps = recipe.value!.steps;
  for (const node of base.value!.nodes.filter(n => n.stage === "prod")) {
    steps.push({ ...newStep(steps, node.name), parameters: node.parameters || "" });
  }
  page.value = 1;
}

/** 保存草稿仅需基本信息，启用前定位未配置的工序，提交成功才更新产品目录。 */
async function submit(activate: boolean) {
  const body = recipe.value!;
  error.value = notice.value = "";
  if (!body.name || !body.ownerId || !base.value) {
    page.value = 0;
    error.value = "请填写产品名称，选择车间及工艺方向和产品生产负责人。";
    return;
  }
  if (activate) {
    if (!body.steps.length) {
      page.value = 1;
      error.value = "请至少添加一道生产工序。";
      return;
    }
    if (missing.value !== -1) {
      selected.value = missing.value;
      const step = body.steps[selected.value];
      page.value = step.name && step.displayNo && step.stepCode ? 2 : 1;
      error.value = (step.name || "第 " + (selected.value + 1) + " 道工序") + " · " + incompleteStep(step);
      return;
    }
    if (!window.confirm("确定启用「" + body.name + "」工艺 V" + (body.version + 1) + "？启用后仅新建批次使用此版本。")) return;
  }
  busy.value = true;
  const change = draft.value ? { draftId: draft.value.id, draftVersion: draft.value.version } : {};
  try {
    if (activate) {
      const id = productId.value;
      await write("/products" + (id ? "/" + id : ""), id ? "PUT" : "POST", { ...body, ...change });
      drafts.value = drafts.value.filter(d => d.id !== draft.value?.id);
      recipe.value = undefined;
      notice.value = body.name + " · 工艺 V" + (body.version + 1) + " 已启用。";
      emit("saved");
    } else {
      const result = await write<{id: string; version: number}>("/product-drafts", "POST", { ...body, productId: productId.value, ...change });
      const item = { id: result.id, version: result.version, productId: productId.value, body: cloneRecipe(body) };
      drafts.value = [item, ...drafts.value.filter(d => d.id !== item.id)];
      draft.value = item;
      saved.value = JSON.stringify(body);
      notice.value = "草稿已保存，尚未用于建批。";
    }
  } catch (e) {
    error.value = (e as Error).message;
  } finally {
    busy.value = false;
  }
}
async function discard(item: ProductDraft) {
  if (!window.confirm("确定放弃「" + item.body.name + "」的草稿吗？已启用版本不会改变。")) return;
  busy.value = true;
  try {
    await write("/product-drafts/" + item.id + "/discard", "POST", { draftVersion: item.version });
    drafts.value = drafts.value.filter(d => d.id !== item.id);
    error.value = "";
    notice.value = "已放弃草稿。";
  } catch (e) {
    error.value = (e as Error).message;
  } finally {
    busy.value = false;
  }
}
</script>

<template>
  <fieldset class="pe" :disabled="busy" aria-label="产品工艺管理">
    <div v-if="draftError" class="pr-error" role="alert">读取草稿失败。{{ draftError }} <button class="text-button" @click="loadDrafts">重试</button></div>
    <template v-if="!recipe">
      <div class="pe-bar">
        <div><h1>{{ title }}</h1><p class="pe-hint">{{ data.canRegister ? "登记产品、指定负责人，按产品配置生产工艺。" : readOnly ? "平台 IT 仅可查看已启用的产品和生产路线。" : "可维护本人负责的产品工艺。" }}</p></div>
        <div class="pr-actions">
          <a class="secondary" href="#/production/dashboard">经营大屏</a>
          <button v-if="data.canRegister" class="primary" @click="create()">＋ 新建产品</button>
        </div>
      </div>
      <p v-if="notice" role="status">{{ notice }}</p>
      <p v-if="error" role="alert" class="pr-error">{{ error }}</p>
      <section v-if="drafts.length" class="pe-box">
        <h2>待启用草稿 <small>{{ drafts.length }}</small></h2>
        <article v-for="item in drafts" :key="item.id" class="pe-line">
          <div><strong>{{ item.body.name }}</strong><p class="pe-hint">{{ item.productId ? '基于 V' + item.body.version : '新产品' }} · {{ item.body.steps.length }} 道工序 · {{ catalog.people.find(u => u.id === item.body.ownerId)?.name || profile?.user.name }}</p></div>
          <div class="pr-actions">
            <button class="text-button" @click="discard(item)">放弃草稿</button>
            <button class="secondary" @click="resume(item)">继续编排</button>
          </div>
        </article>
      </section>
      <section class="pe-box">
        <h2>已启用产品 <small>{{ products.length }}</small></h2>
        <p v-if="!products.length" class="pe-empty">{{ ownOnly ? "暂无指派给你的已启用产品。" : "暂无已启用产品。" }}</p>
        <article v-for="p in products" :key="p.id" class="pe-line">
          <div><div class="pr-actions"><strong>{{ p.name }}</strong><span class="pe-tag">工艺 V{{ p.version }}</span></div>
            <p class="pe-hint">{{ routeTitle(p.templateCode) }} {{ p.specification ? ' · ' + p.specification : '' }} · 负责人 {{ p.owner }}</p>
          </div>
          <div class="pr-actions">
            <button class="text-button" @click="edit(p, 'view')">查看工艺</button>
            <button v-if="data.canRegister" class="text-button" @click="edit(p, 'copy')">复制为新产品</button>
            <template v-if="p.canEdit">
              <button v-if="drafts.some(d => d.productId === p.id)" class="secondary" @click="resume(drafts.find(d => d.productId === p.id)!)">继续编排</button>
              <button v-else class="secondary" @click="edit(p, 'edit')">编辑产品</button>
            </template>
          </div>
        </article>
      </section>
      <div v-if="data.canRegister" class="pr-actions">
        <span class="pe-hint">从示例新建</span>
        <button class="secondary" @click="create('sugar')">MaXtar 35 HPR · 溶糖示例</button>
        <button v-for="sample in samples" :key="sample.template" class="secondary" @click="create(sample)">{{ sample.name }} · 模拟</button>
      </div>
    </template>
    <template v-else>
      <div class="pe-bar">
        <div>
          <div class="pe-crumb">生产中心 <span>/</span> <button @click="close">{{ title }}</button> <span>/</span> {{ viewing ? '工艺详情' : '工艺编排' }}</div>
          <div class="pr-actions"><h1>{{ recipe.name || "新建产品" }}</h1><span class="pe-tag">{{ status }}</span></div>
        </div>
        <div class="pr-actions">
          <button class="text-button" @click="close">返回列表</button>
          <button v-if="!viewing" class="secondary" @click="submit(false)">保存草稿</button>
          <button v-if="!viewing && page === 3" class="primary" @click="submit(true)">启用工艺 V{{ recipe.version + 1 }}</button>
        </div>
      </div>
      <div v-if="!viewing" class="pe-bar">
        <nav class="pe-tabs" aria-label="产品登记步骤">
          <button v-for="(name, i) in pages" :key="name" :aria-current="page === i ? 'step' : undefined" @click="page = i; error = ''"><small>{{ i + 1 }}</small>{{ name }}</button>
        </nav>
        <small v-if="example" class="pe-hint">模拟数据，请按实际工艺核对编号、设备和记录项。</small>
        <small v-else-if="recipe.version" class="pe-hint">基于 V{{ recipe.version }} · 启用后仅新批次使用新版本</small>
      </div>
      <p v-if="error" role="alert" class="pr-error">{{ error }}</p>
      <p v-else-if="notice && !dirty" role="status">{{ notice }}</p>
      <section v-if="page === 0" class="pe-box pe-stack">
        <h2>基本信息</h2>
        <div class="pe-pair">
          <label>产品名称<input v-model.trim="recipe.name" maxlength="120" required placeholder="填写产品全称" /></label>
          <label>产品规格<input v-model.trim="recipe.specification" maxlength="120" placeholder="选填，如 100 L" /></label>
          <label>车间及工艺方向<select :value="recipe.template" required @change="changeBase">
            <option v-for="r in data.routes" :key="r.code" :value="r.code">{{ routeTitle(r.code) }}</option>
          </select></label>
          <label>产品生产负责人<select v-if="data.canRegister" v-model="recipe.ownerId" required>
            <option value="">请选择</option>
            <option v-for="u in catalog.people" :key="u.id" :value="u.id" :disabled="u.ownerAccess === 'NONE'">{{ u.name }} · {{ u.employeeNo }}{{ u.ownerAccess === 'NONE' ? '（无工艺维护权限）' : '' }}</option>
          </select><input v-else :value="owner" readonly /></label>
        </div>
        <p v-if="ownerWarning" class="pe-hint">{{ ownerWarning }}</p>
        <p class="pe-hint">指令、领料、备料等公共节点沿用基础路线。只需编排本产品的生产工序。</p>
        <div class="pr-actions">
          <button class="primary" @click="page = 1">下一步 · 工艺路线</button>
          <button v-if="base && !recipe.steps.length" class="secondary" @click="importRoute">带入基础路线的生产工序</button>
        </div>
      </section>
      <div v-if="page === 3" class="pe-bar pe-summary">
        <span>{{ routeTitle(recipe.template) }} {{ recipe.specification ? ' · ' + recipe.specification : '' }} · 负责人 {{ owner }}</span>
        <span v-if="!viewing && (!recipe.steps.length || missing !== -1)">尚有工序待编排</span>
        <span v-else>只读预览</span>
      </div>
      <p v-if="page === 3 && !viewing && ownerWarning" class="pe-hint">{{ ownerWarning }}</p>
      <ProductionTemplateEditor v-show="page !== 0" v-model:page="page" v-model:index="selected" :steps="recipe.steps"
        :workshop="base?.workshop || ''" :equipment="equipment" />
    </template>
  </fieldset>
</template>
<style src="./productionRecipe.css"></style>
