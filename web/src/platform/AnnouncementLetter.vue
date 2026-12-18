<script setup lang="ts">
import MarkdownImageView from "./MarkdownImageView.vue";
import RichTextView from "./RichTextView.vue";
import { type Announcement, portalTime } from "./portal";

defineProps<{ item: Announcement; manage?: boolean }>();
</script>

<template>
  <article class="portal-letterhead">
    <div class="portal-letter-content">
      <h1>{{ item.title }}</h1>
      <div class="portal-letter-meta">
        <span class="portal-letter-source">{{ item.publisherDepartment }}{{ item.category }}</span>
        <span>发布人：{{ item.publisherName || "尚未发布" }}</span>
        <span>发布时间：<time :datetime="item.publishedAt || undefined">{{ portalTime(item.publishedAt) }}</time></span>
      </div>
      <MarkdownImageView v-if="item.contentFormat === 'MARKDOWN'" class="portal-letter-body"
        :value="item.body ?? ''" :image-keys="item.imageKeys"
        :image-base="`/api/v1/${manage ? 'admin/' : ''}portal/announcements/${item.id}/images`" numbered />
      <RichTextView v-else class="portal-letter-body" :value="item.body" />
      <div v-if="item.publisherDepartment || item.publishedAt" class="portal-letter-signature">
        <p>{{ item.publisherDepartment }}</p>
        <time>{{ item.publishedAt ? portalTime(item.publishedAt).slice(0, 10) : "" }}</time>
      </div>
    </div>
  </article>
</template>
