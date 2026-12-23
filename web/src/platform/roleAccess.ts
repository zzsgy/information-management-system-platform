import { computed } from "vue";
import { can, profile } from "./api";

/** 平台 IT 任职独立于公盘及档案模块角色。 */
export const systemAdministrator = computed(
  () =>
    !!profile.value?.roles.some(
      (role) => role.module === "PLATFORM" && role.code === "IT_ADMIN",
    ),
);
/** 档案交接、改派和通知队列还要求有效的档案超级管理员任职。 */
export const archiveSuperAdministrator = computed(() =>
  !!profile.value?.roles.some(role => role.module === "ARCHIVE" && role.code === "SUPER_ADMIN"),
);
export const canAssignRoles = computed(() => systemAdministrator.value && can("PLATFORM.ROLES_MANAGE"));
/** 入口与公盘诊断接口一致，对象可见性由公盘继续核验。 */
export const canDiagnoseDrive = computed(() => canAssignRoles.value && can("DRIVE.ROLES_MANAGE") && can("DRIVE.ACCESS"));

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
