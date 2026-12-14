import { computed } from "vue";
import { can, profile } from "./api";

/** 平台 IT 任职独立于公盘及档案模块角色。 */
export const systemAdministrator = computed(
  () =>
    !!profile.value?.roles.some(
      (role) => role.module === "PLATFORM" && role.code === "IT_ADMIN",
    ),
);
export const canAssignRoles = computed(() => systemAdministrator.value && can("PLATFORM.ROLES_MANAGE"));

const modules = [
  { code: "PLATFORM", name: "平台" },
  { code: "DRIVE", name: "公盘" },
  { code: "ARCHIVE", name: "档案" },
];
export const availableModules = computed(() =>
  modules.filter(
    (module) =>
      can(`${module.code}.ROLES_MANAGE`) ||
      (module.code === "ARCHIVE" && can("ARCHIVE.INITIAL_ADMIN_ASSIGN")),
  ),
);
