<script setup lang="ts">
import { computed } from "vue";
import MarkdownImageEditor from "./MarkdownImageEditor.vue";
import MarkdownImageView from "./MarkdownImageView.vue";
import RichTextEditor from "./RichTextEditor.vue";
import RichTextView from "./RichTextView.vue";
import { materialLabels, meetingMaterialImageBase, type MeetingDetail } from "./meeting";

const props = defineProps<{ meeting: MeetingDetail; editable?: boolean }>();
const markdown = defineModel<string | null>("markdown");
const legacy = defineModel<string | null>("legacy");

/** 纪要按原材料加载截图。详情中的材料和图片接口均已按当前查看人鉴权。 */
const submissions = computed(() => {
  if (props.meeting.minutes?.materialsText === undefined) return [];
  return props.meeting.attendees.flatMap((person) =>
    (person.materials ?? []).flatMap((material) => {
      const base = meetingMaterialImageBase(props.meeting.id, material);
      if (!base || !material.data.imageKeys?.length) return [];
      return [{
        id: base,
        author: person.name,
        label: materialLabels[material.kind],
        images: material.data.imageKeys.map((key) => ({
          reference: "meeting-material-image/" + material.attendeeId + "/" + material.kind + "/" + key,
          url: base + "/" + key,
        })),
      }];
    }),
  );
});
const references = computed(() => new Map(submissions.value.flatMap((submission) =>
  submission.images.map(({ reference, url }) => [reference, url] as const),
)));
/** 已保存的旧汇总可能只剩占位符。保留发起人编辑的文字，并展示原件里的截图。 */
const showHistoricalImages = computed(() =>
  submissions.value.length > 0 && (markdown.value == null ||
    (markdown.value.includes("[图片]") &&
      ![...references.value.keys()].some((reference) => markdown.value!.includes(reference)))),
);
</script>

<template>
  <template v-if="editable">
    <MarkdownImageEditor v-if="markdown != null" v-model="markdown"
      label="会前材料汇总" :rows="7" :limit="4100000" :initial-preview="!!markdown"
      :image-references="references" references-only numbered />
    <RichTextEditor v-else :model-value="legacy ?? ''" label="会前材料汇总"
      :rows="7" :limit="4100000" @update:model-value="legacy = $event" />
  </template>
  <template v-else-if="markdown ?? legacy">
    <h3>会前材料汇总</h3>
    <MarkdownImageView v-if="markdown != null" :value="markdown" :image-references="references" numbered />
    <RichTextView v-else :value="legacy" />
  </template>
  <section v-if="showHistoricalImages" class="minutes-images">
    <h4>会前材料截图</h4>
    <div v-for="submission in submissions" :key="submission.id" class="minutes-image-group">
      <p>{{ submission.author }} · {{ submission.label }}</p>
      <img
        v-for="(image, index) in submission.images"
        :key="image.reference"
        :src="image.url"
        :alt="submission.author + '的' + submission.label + '截图 ' + (index + 1)"
        loading="lazy"
      />
    </div>
  </section>
</template>

<style scoped>
.minutes-images,
.minutes-image-group { display: grid; gap: 8px; min-width: 0; }
.minutes-images h4,
.minutes-image-group p { margin: 0; }
.minutes-image-group p { color: var(--text-secondary); }
.minutes-image-group img {
  display: block;
  max-width: 100%;
  height: auto;
  border: 1px solid var(--line);
  border-radius: 6px;
}
</style>
