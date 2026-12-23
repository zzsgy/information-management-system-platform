<script setup lang="ts">
import { can } from "./api";
import ArchiveLedger from "./ArchiveLedger.vue";
import ArchiveBrowse from "./ArchiveBrowse.vue";
const browse = new URLSearchParams(location.hash.split("?")[1]).get("view") === "browse";
</script>
<template>
  <ArchiveLedger v-if="!browse && can('ARCHIVE.CATALOG_MANAGE')" />
  <ArchiveBrowse v-else />
</template>
