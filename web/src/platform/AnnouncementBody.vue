<script setup lang="ts">
import { computed, defineAsyncComponent } from "vue";
import { decodeNotice } from "./announcementFormat";
import type { MarkdownImageDraft } from "./markdownImages";
import MarkdownImageView from "./MarkdownImageView.vue";
import RichTextView from "./RichTextView.vue";

/** 公告预览与员工、管理员阅读共用一条路径。历史公告仍按原格式显示。 */
const props = defineProps<{
  value: string;
  legacy?: boolean;
  imageBase?: string;
  imageKeys?: string[];
  images?: MarkdownImageDraft[];
}>();
const DocumentText = defineAsyncComponent(() => import("./PartyText.vue"));
const layout = computed(() =>
  props.legacy ? undefined : decodeNotice(props.value, props.imageKeys),
);
/** 仅从本次选图及当前接口授权的图片集合解析地址。 */
function media(page: number) {
  const key = layout.value?.keys[page - 1];
  return (
    props.images?.find((image) => image.id === key)?.dataUrl ??
    props.imageBase + "/" + key
  );
}
</script>
<template>
  <RichTextView v-if="legacy" class="portal-letter-body" :value="value" />
  <DocumentText
    v-else-if="layout"
    :key="value"
    class="portal-letter-body"
    notice
    readonly
    :content="layout.content"
    :formats="layout.formats"
    :offsets="layout.offsets"
    :media="media"
  />
  <MarkdownImageView
    v-else
    class="portal-letter-body"
    :value="value"
    :images="images"
    :image-base="imageBase"
    :image-keys="imageKeys"
    numbered
  />
</template>
