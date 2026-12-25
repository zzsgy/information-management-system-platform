<script setup lang="ts">
import { computed, ref } from "vue";
import Icon from "../preview/PlatformIcon.vue";
import CommunityMessageBody from "./CommunityMessageBody.vue";
import { pollLink } from "./pollLink";

/** 分享只生成员工可访问的同站链接。查看和投票仍需接收者自己的登录会话。 */
const props = defineProps<{ id: string; title: string; survey?: boolean }>();
const name = computed(() => (props.survey ? "问卷" : "投票"));
const link = computed(() => pollLink(location, props.id));
const dialog = ref<HTMLDialogElement>();
const address = ref<HTMLTextAreaElement>();
const hint = ref("");
const canShare = typeof navigator.share === "function";

/** 每次打开清空上次反馈，避免误将旧的复制结果用于另一项投票。 */
function open() {
  hint.value = "";
  dialog.value?.showModal();
}

/** 浏览器不允许访问剪贴板时保留可选中的链接，支持手工复制。 */
async function copy() {
  try {
    await navigator.clipboard.writeText(link.value);
    hint.value = "链接已复制，可以发给同事了。";
  } catch {
    address.value?.focus();
    address.value?.select();
    hint.value = "浏览器未允许自动复制，请手动复制选中的链接。";
  }
}

/** 仅在用户主动选择系统分享时唤起设备的分享菜单，不传递选项、投票人或票数。 */
async function share() {
  hint.value = "";
  try {
    await navigator.share({ title: "百林社区" + name.value, url: link.value });
    dialog.value?.close();
  } catch (e) {
    if ((e as Error).name !== "AbortError")
      hint.value = "无法打开系统分享，请使用复制链接。";
  }
}
</script>

<template>
  <button type="button" class="poll-share" aria-haspopup="dialog" @click="open">
    <Icon name="share" :size="16" />分享{{ name }}
  </button>
  <dialog
    ref="dialog"
    class="form-dialog poll-dialog"
    :aria-label="'分享' + name"
  >
    <header>
      <h2>分享{{ name }}</h2>
      <button
        type="button"
        class="icon-button"
        aria-label="关闭"
        @click="dialog?.close()"
      >
        <Icon name="close" :size="18" />
      </button>
    </header>
    <a :href="link" class="poll-link" @click="dialog?.close()">
      <CommunityMessageBody :body="title || '查看投票'" compact /><Icon
        name="arrow"
        :size="16"
      />
    </a>
    <p>同事打开链接并登录平台后，可直接进入这项{{ name }}。</p>
    <textarea
      ref="address"
      rows="3"
      spellcheck="false"
      :aria-label="name + '链接'"
      readonly
      :value="link"
      @click="address?.select()"
    />
    <footer>
      <button v-if="canShare" type="button" class="secondary" @click="share">
        系统分享
      </button>
      <button type="button" class="primary" @click="copy">复制链接</button>
    </footer>
    <p v-if="hint" class="share-hint" role="status">{{ hint }}</p>
  </dialog>
</template>

<style scoped>
/* 独立操作与投票选项分离，小屏标题可折行，链接可整段选中。 */
.poll-share {
  display: inline-flex;
  align-items: center;
  flex: none;
  gap: 6px;
  padding: 7px 12px;
  border: 1px solid color-mix(in srgb, var(--brand) 32%, var(--line));
  border-radius: 8px;
  background: var(--surface);
  font-size: 13px;
  font-weight: 600;
  color: var(--brand);
}
.poll-share:hover,
.poll-share:focus-visible {
  border-color: var(--brand);
  background: var(--brand-soft);
}
.poll-dialog {
  width: min(460px, calc(100vw - 32px));
  padding: clamp(18px, 4vw, 24px);
  background: var(--surface);
  border: 1px solid var(--line);
}
.poll-dialog header,
.poll-dialog footer,
.poll-link {
  display: flex;
  align-items: center;
  gap: 10px;
}
.poll-dialog header {
  justify-content: space-between;
}
.poll-dialog h2 {
  margin: 0;
  font-size: 18px;
}
.poll-dialog .icon-button {
  display: grid;
  place-items: center;
  padding: 0;
  width: 32px;
  height: 32px;
}
.poll-link {
  margin: 18px 0 6px;
  font-size: 16px;
  font-weight: 600;
  text-decoration: none;
  overflow-wrap: anywhere;
  color: var(--brand);
}
.poll-link:hover {
  text-decoration: underline;
}
.poll-link svg {
  flex: none;
}
.poll-dialog p {
  margin: 0;
  line-height: 1.65;
  font-size: 13px;
  color: var(--text-secondary);
}
.poll-dialog textarea {
  display: block;
  field-sizing: content;
  resize: none;
  word-break: break-all;
  max-height: 8em;
  line-height: 1.55;
  margin-top: 14px;
  width: 100%;
  min-width: 0;
  background: var(--surface-muted);
  font-size: 14px;
}
.poll-dialog footer {
  justify-content: flex-end;
  flex-wrap: wrap;
  margin-top: 20px;
}
.poll-dialog .share-hint {
  color: var(--brand);
  margin-top: 12px;
  text-align: end;
}
</style>
