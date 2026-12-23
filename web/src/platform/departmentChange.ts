import { api, type User } from "./api";

/** 资料更正和正式转岗共用服务端核算，专项经办人仅能查看人员标识和影响数量。 */
export interface DepartmentChangePreview {
  /** 读取预览时的账号版本，转岗提交时用于并发校验。 */
  user: Pick<User, "id" | "name" | "employeeNo" | "departmentId" | "rowVersion">;
  /** 授权、在审申请和实物借阅数量。 */
  counts: Record<string, number>;
  /** 全部角色中仅资料更正可以保留的公司级任职数。 */
  companyRoles: number;
  /** 变更前必须完成的职责交接。 */
  blockers: string[];
}

/** 由人员管理员或转岗经办人按员工标识查询，权限及目标限制由服务端判定。 */
export function departmentChangePreview(userId: string) {
  return api<DepartmentChangePreview>(
    `/admin/users/${encodeURIComponent(userId)}/department-change-preview`,
  );
}
