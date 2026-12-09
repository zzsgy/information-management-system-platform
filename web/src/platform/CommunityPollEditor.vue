<script setup lang="ts">
import { ref } from "vue";
import { api } from "./api";
/** 选项可在开放投票发布之后由同事逐项补充；发起请求重试沿用同一操作号。 */
const emit = defineEmits<{ published: []; cancel: [] }>();
const title = ref(""),
  body = ref(""),
  source = ref("fixed"),
  multiple = ref(false),
  limit = ref(2),
  end = ref(""),
  options = ref("");
const error = ref(""),
  busy = ref(false);
let retry: { json: string; id: string } | undefined;
async function submit() {
  if (busy.value) return;
  error.value = "";
  const labels = options.value
    .split(/\r?\n/)
    .map((s) => s.trim())
    .filter(Boolean);
  if (source.value === "fixed" && labels.length < 2) {
    error.value = "固定选项至少需要两项，每行填写一项。";
    return;
  }
  if (end.value && new Date(end.value).getTime() <= Date.now()) {
    error.value = "请选择未来的截止时间。";
    return;
  }
  const json = JSON.stringify({
    title: title.value.trim(),
    body: body.value.trim(),
    allowOptions: source.value === "open",
    maxChoices: multiple.value ? limit.value : 1,
    closesAt: end.value ? new Date(end.value).toISOString() : null,
    options: labels,
  });
  if (retry?.json !== json) retry = { json, id: crypto.randomUUID() };
  busy.value = true;
  try {
    await api("/community/polls", {
      method: "POST",
      headers: { "X-Operation-Id": retry.id },
      body: json,
    });
    emit("published");
  } catch (e) {
    error.value = (e as Error).message;
  } finally {
    busy.value = false;
  }
}
</script>
<template>
  <form class="forum-card hub-editor" @submit.prevent="submit">
    <fieldset :disabled="busy">
      <legend>发起投票</legend>
      <label
        >投票主题<input
          v-model="title"
          required
          maxlength="120"
          placeholder="希望大家一起决定什么？"
      /></label>
      <label
        >补充说明（选填）<textarea v-model="body" rows="2" maxlength="3000" />
      </label>
      <div class="hub-fields">
        <label
          >选项来源<select v-model="source">
            <option value="fixed">发起人设定</option>
            <option value="open">允许同事补充</option>
          </select></label
        >
        <label
          >投票方式<select v-model="multiple">
            <option :value="false">单选</option>
            <option :value="true">多选</option>
          </select></label
        >
        <label v-if="multiple"
          >每人最多选几项<input
            type="number"
            v-model.number="limit"
            min="2"
            max="20"
            required
        /></label>
        <label
          >截止时间（选填）<input v-model="end" type="datetime-local"
        /></label>
      </div>
      <label
        >{{ source === "fixed" ? "候选选项" : "起始选项（可留空）"
        }}<textarea v-model="options" rows="4" placeholder="每行一个选项" />
      </label>
      <p v-if="error" class="form-error" role="alert">{{ error }}</p>
      <div class="hub-actions">
        <button type="button" class="secondary" @click="emit('cancel')">
          取消</button
        ><button class="primary">发布投票</button>
      </div>
    </fieldset>
  </form>
</template>
