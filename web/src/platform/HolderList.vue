<script setup lang="ts">
import { onMounted, ref } from "vue";
import { api, query, type Page } from "./api";

interface Holder {
  id: string;
  employeeNo: string;
  name: string;
  department: string;
  status: string;
  valid: boolean;
  passwordSetupRequired: boolean;
}
const props = defineProps<{ roleId?: string; duty?: string; assignable?: boolean }>();
const emit = defineEmits<{ choose: [slot: "principal" | "alternate", person: Holder] }>();
const keyword = ref("");
const result = ref<Page<Holder>>();
const error = ref("");
const busy = ref(false);

async function load(page = 1) {
  error.value = "";
  busy.value = true;
  try {
    result.value = await api<Page<Holder>>("/admin/holders?" + query({
      roleId: props.roleId, duty: props.duty, keyword: keyword.value.trim(), page, pageSize: 10,
    }));
  } catch (failure) {
    result.value = undefined;
    error.value = (failure as Error).message;
  } finally {
    busy.value = false;
  }
}
onMounted(() => load());
</script>

<template>
  <section class="holders" aria-label="人员名单">
    <div class="filters">
      <input v-model="keyword" type="search" aria-label="筛选人员名单" placeholder="姓名、工号或部门"
        maxlength="200" @keydown.enter.prevent="load()" :disabled="busy" />
      <button type="button" class="secondary" :disabled="busy" @click="load()">查询</button>
      <span v-if="result">共 {{ result.total }} 人</span>
    </div>
    <p v-if="error" role="alert" class="form-error">{{ error }}</p>
    <p v-else-if="busy" role="status">正在读取名单…</p>
    <template v-else-if="result">
      <p v-if="!result.items.length" class="muted">没有匹配的人员</p>
      <div class="holder" v-for="person in result.items" :key="person.id">
        <span><a :href="'#/roles?view=effective&userId=' + person.id">{{ person.name }} · {{ person.employeeNo }}</a>
          <small>{{ person.department }}</small></span>
        <span v-if="roleId" class="muted">{{ person.status !== "ACTIVE" ? "账号未启用" : person.passwordSetupRequired ? "待设密" : !person.valid ? "任职未生效" : "在任" }}</span>
        <span v-if="assignable" class="filters">
          <button type="button" class="text-button" @click="emit('choose','principal',person)">设为主办</button>
          <button type="button" class="text-button" @click="emit('choose','alternate',person)">设为备份</button>
        </span>
      </div>
      <div class="filters" v-if="result.total > result.pageSize">
        <button type="button" class="secondary" :disabled="result.page === 1" @click="load(result.page - 1)">上一页</button>
        第 {{ result.page }} 页
        <button type="button" class="secondary" :disabled="result.page * result.pageSize >= result.total" @click="load(result.page + 1)">下一页</button>
      </div>
    </template>
  </section>
</template>

<style scoped>
.holders { margin: 12px 0; padding: 12px; background: var(--surface-muted); border-radius: 10px; }
.holder, .filters { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; }
.holder { justify-content: space-between; padding: 9px 0; border-bottom: 1px solid var(--line); overflow-wrap: anywhere; }
.filters input { width: min(260px,100%); }
.holder a { color: var(--brand); }
.holder small { display: block; color: var(--text-secondary); }
</style>
