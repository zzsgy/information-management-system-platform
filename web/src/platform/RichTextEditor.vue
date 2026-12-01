<script setup lang="ts">
import { onMounted, ref, watch } from "vue";
import { formattedText, reportMarkup, richMarkup } from "./formattedText";
import { vNumbered } from "./meetingNumbered";

/** 编辑器复用原正文字段长度，格式标记也计入保存上限。 */
const props = withDefaults(defineProps<{
  label: string;
  limit?: number;
  rows?: number;
  placeholder?: string;
  required?: boolean;
  disabled?: boolean;
  /** 只在允许保存表格的会议决议编辑器启用。 */
  tables?: boolean;
}>(), { rows: 4 });
const model = defineModel<string>({ default: "" });
const editor = ref<HTMLElement>();
const validator = ref<HTMLTextAreaElement>();
const attempted = ref(false);
const choosingTable = ref(false);
const tableRows = ref(3);
const tableColumns = ref(3);
const cell = ref<HTMLTableCellElement>();
/** 打开行列数面板后，仍从原来的编辑位置插入。 */
let tablePosition: Range | undefined;
const tools = [
  ["bold", "加粗", "B"],
  ["italic", "斜体", "I"],
  ["underline", "下划线", "U"],
  ["insertUnorderedList", "项目列表", "•"],
  ["insertOrderedList", "编号列表", "1."],
] as const;

/** 外部清空或加载另一条记录时才写 DOM，避免用户输入时光标跳动。 */
function updateEditor() {
  const element = editor.value;
  if (!element || formattedText(element.innerText, element.innerHTML, props.tables) === model.value) return;
  const markup = richMarkup(model.value, props.tables);
  if (markup === undefined) element.textContent = model.value;
  else element.innerHTML = markup;
  cell.value = undefined;
}
onMounted(updateEditor);
watch(model, updateEditor, { flush: "post" });

function updateModel() {
  if (editor.value)
    model.value = formattedText(editor.value.innerText, editor.value.innerHTML, props.tables);
}
/** 会前材料同时保存完整纯文本，供纪要自动汇总。 */
function read() {
  return {
    text: editor.value?.innerText.trim() ?? "",
    html: reportMarkup(editor.value?.innerHTML ?? ""),
  };
}
defineExpose({ read });
function format(command: string) {
  editor.value?.focus();
  document.execCommand(command);
  updateModel();
}
function paste(event: ClipboardEvent) {
  const markup = reportMarkup(event.clipboardData?.getData("text/html") ?? "", props.tables);
  if (markup) document.execCommand("insertHTML", false, markup);
  else document.execCommand("insertText", false, event.clipboardData?.getData("text/plain") ?? "");
  updateModel();
}
function locateCell() {
  if (!props.tables) return;
  const node = window.getSelection()?.anchorNode;
  const current = (node instanceof Element ? node : node?.parentElement)?.closest<HTMLTableCellElement>("td,th");
  cell.value = current && editor.value?.contains(current) ? current : undefined;
}
function showTablePicker() {
  const selection = window.getSelection();
  const range = selection?.rangeCount ? selection.getRangeAt(0) : undefined;
  tablePosition = range && editor.value?.contains(range.commonAncestorContainer) ? range.cloneRange() : undefined;
  choosingTable.value = true;
}
function insertTable() {
  const element = editor.value;
  if (!element || !Number.isInteger(tableRows.value) || !Number.isInteger(tableColumns.value) ||
      tableRows.value < 2 || tableRows.value > 30 || tableColumns.value < 1 || tableColumns.value > 12) return;
  const header = "<tr>" + "<th><br></th>".repeat(tableColumns.value) + "</tr>";
  const row = "<tr>" + "<td><br></td>".repeat(tableColumns.value) + "</tr>";
  const range = tablePosition && element.contains(tablePosition.commonAncestorContainer)
    ? tablePosition : document.createRange();
  if (range !== tablePosition) {
    range.selectNodeContents(element);
    range.collapse(false);
  }
  element.focus();
  const selection = window.getSelection();
  selection?.removeAllRanges();
  selection?.addRange(range);
  document.execCommand("insertHTML", false,
    "<table><thead>" + header + "</thead><tbody>" + row.repeat(tableRows.value - 1) + "</tbody></table><p><br></p>");
  choosingTable.value = false;
  tablePosition = undefined;
  locateCell();
  updateModel();
}

/** 以光标所在单元格为基准，增删时把光标留在可编辑的位置。 */
function editTable(action: "addRow" | "addColumn" | "removeRow" | "removeColumn" | "removeTable") {
  const current = cell.value;
  const row = current?.closest("tr");
  const table = row?.closest("table");
  if (!current || !row || !table || !editor.value?.contains(table)) return;
  const column = current.cellIndex;
  let next: HTMLElement | undefined = current;
  if (action === "addRow") {
    const target = row.parentElement?.tagName === "THEAD"
      ? (table.tBodies[0] ?? table.createTBody()).insertRow(0)
      : table.insertRow(row.rowIndex + 1);
    for (const _ of row.cells) target.insertCell().append(document.createElement("br"));
    next = target.cells[column];
  } else if (action === "addColumn") {
    for (const tableRow of table.rows) {
      const newCell = document.createElement(tableRow.cells[column]?.tagName === "TH" ? "th" : "td");
      newCell.append(document.createElement("br"));
      tableRow.insertBefore(newCell, tableRow.cells[column + 1] ?? null);
      if (tableRow === row) next = newCell;
    }
  } else if (action === "removeTable" || (action === "removeRow" && table.rows.length === 1) ||
      (action === "removeColumn" && [...table.rows].every((tableRow) => tableRow.cells.length === 1))) {
    next = document.createElement("p");
    next.append(document.createElement("br"));
    table.replaceWith(next);
  } else if (action === "removeRow") {
    const index = row.rowIndex;
    table.deleteRow(index);
    const remaining = table.rows[Math.min(index, table.rows.length - 1)];
    next = remaining?.cells[Math.min(column, remaining.cells.length - 1)];
  } else {
    for (const tableRow of table.rows) {
      if (tableRow.cells[column]) tableRow.deleteCell(column);
    }
    const remaining = table.rows[row.rowIndex];
    next = remaining?.cells[Math.min(column, remaining.cells.length - 1)]
      ?? table.querySelector<HTMLTableCellElement>("td,th") ?? undefined;
  }
  if (next) {
    editor.value.focus();
    window.getSelection()?.collapse(next, 0);
  }
  locateCell();
  updateModel();
}
function focusInvalid(event: Event) {
  event.preventDefault();
  attempted.value = true;
  editor.value?.focus();
}
watch(model, (value) => validator.value?.setCustomValidity(
  props.limit && value.length > props.limit ? `正文及格式超过 ${props.limit} 字符` : "",
), { flush: "post" });
</script>

<template>
  <div class="rich-field">
    <span class="rich-label">{{ label }}</span>
    <div class="rich-editor">
    <div class="rich-toolbar" role="toolbar" :aria-label="label + '格式'">
      <button
        v-for="[command, name, glyph] in tools"
        :key="command"
        :class="command"
        type="button"
        :title="name"
        :aria-label="name"
        :disabled="disabled"
        @mousedown.prevent
        @click="format(command)"
      >{{ glyph }}</button>
      <template v-if="tables">
        <button type="button" :disabled="disabled || !!cell" :aria-expanded="choosingTable"
          @mousedown.prevent @click="showTablePicker">插入表格</button>
        <template v-if="cell">
          <button type="button" :disabled="disabled" @mousedown.prevent @click="editTable('addRow')">加行</button>
          <button type="button" :disabled="disabled" @mousedown.prevent @click="editTable('addColumn')">加列</button>
          <button type="button" :disabled="disabled" @mousedown.prevent @click="editTable('removeRow')">删行</button>
          <button type="button" :disabled="disabled" @mousedown.prevent @click="editTable('removeColumn')">删列</button>
          <button type="button" :disabled="disabled" @mousedown.prevent @click="editTable('removeTable')">删除表格</button>
        </template>
      </template>
    </div>
    <div v-if="choosingTable" class="rich-table-picker" @keydown.enter.prevent="insertTable">
      <label>总行数（含表头）<input v-model.number="tableRows" type="number" min="2" max="30" :disabled="disabled" /></label>
      <label>列数<input v-model.number="tableColumns" type="number" min="1" max="12" :disabled="disabled" /></label>
      <button type="button" :disabled="disabled" @click="insertTable">插入</button>
      <button type="button" @click="choosingTable = false">取消</button>
    </div>
    <div
      ref="editor"
      v-numbered
      class="rich-input"
      :contenteditable="!disabled"
      :style="{ minHeight: (rows * 1.5 + 1.5) + 'em' }"
      role="textbox"
      :aria-label="label"
      aria-multiline="true"
      :aria-required="required || undefined"
      :aria-disabled="disabled || undefined"
      :data-placeholder="placeholder"
      @input="updateModel"
      @click="locateCell"
      @keyup="locateCell"
      @paste.prevent="paste"
      @drop.prevent
    />
    <textarea
      ref="validator" class="rich-validator" tabindex="-1" aria-hidden="true"
      :value="model" :required="required" :disabled="disabled" @invalid="focusInvalid"
    />
    <p v-if="limit && model.length > limit" class="form-error" role="alert">
      正文及格式超过 {{ limit }} 字符，请缩短后保存。
    </p>
    <p v-else-if="attempted && required && !model.trim()" class="form-error" role="alert">
      请填写{{ label }}。
    </p>
    </div>
  </div>
</template>

<style scoped>
.rich-field {
  min-width: 0;
  display: grid;
  gap: 6px;
}
.rich-label {
  font-size: 13px;
  font-weight: 500;
}
.rich-editor {
  min-width: 0;
  position: relative;
  border: 1px solid var(--line, #d6e0e7);
  border-radius: 8px;
  background: var(--surface);
  color: var(--ink);
}
.rich-editor:focus-within {
  border-color: var(--brand, #00828a);
}
.rich-toolbar {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
  padding: 5px 8px;
  border-bottom: 1px solid var(--line, #d6e0e7);
  background: var(--surface-muted, #f4f7f9);
  border-radius: 8px 8px 0 0;
}
.rich-toolbar button {
  min-width: 32px;
  min-height: 30px;
  padding: 2px 6px;
  border: 1px solid transparent;
  border-radius: 4px;
  background: transparent;
  color: inherit;
}
.rich-toolbar button:hover:not(:disabled),
.rich-toolbar button:focus-visible {
  border-color: var(--line, #d6e0e7);
  background: var(--surface);
}
.bold { font-weight: 700; }
.italic { font-style: italic; }
.underline { text-decoration: underline; }
.rich-input {
  padding: 10px 12px;
  outline: none;
  line-height: 1.5;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  overflow-x: auto;
}
.rich-table-picker {
  display: flex;
  align-items: end;
  flex-wrap: wrap;
  gap: 8px;
  padding: 8px 12px;
  border-bottom: 1px solid var(--line, #d6e0e7);
}
.rich-table-picker label { display: grid; gap: 3px; font-size: 13px; }
.rich-table-picker input { width: 6em; }
.rich-input :deep(table) { border-collapse: collapse; margin-block: 0.5em; }
.rich-input :deep(th),
.rich-input :deep(td) {
  min-width: 5em;
  border: 1px solid var(--line, #d6e0e7);
  padding: 0.35em 0.6em;
  text-align: start;
  vertical-align: top;
}
.rich-input :deep(th) { background: var(--surface-muted, #f4f7f9); }
.rich-input:empty::before {
  content: attr(data-placeholder);
  color: var(--text-secondary);
  pointer-events: none;
}
textarea.rich-validator {
  position: absolute;
  width: 1px;
  height: 1px;
  min-height: 0;
  opacity: 0;
  padding: 0;
  pointer-events: none;
}
.rich-editor .form-error {
  margin: 0;
  padding: 0 12px 8px;
}
</style>
