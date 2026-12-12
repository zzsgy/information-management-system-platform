import { describe, expect, it } from "vitest";
import {
  alarmDeviation,
  markerOffset,
  isCurrentAlarm,
  batchAlarmLabel,
} from "../../src/platform/productionBoardAlarms";

describe("经营大屏报警展示", () => {
  const original = {
    nodeName: "溶糖",
    equipment: "溶糖罐 TK101",
    instrument: "温度",
    direction: "HIGH" as const,
  };
  it("报警按发生时的罐号和工序识别，换罐或转序后不再标红当前设备", () => {
    const same = { nodeName: "溶糖", equipment: "TK101" };
    expect(isCurrentAlarm(same, original)).toBe(true);
    expect(batchAlarmLabel(same, original)).toBe("温度高报警");
    expect(isCurrentAlarm({ ...same, nodeName: "清洗" }, original)).toBe(false);
    const changed = { equipment: "TK202", nodeName: "乳化" };
    expect(isCurrentAlarm(changed, original)).toBe(false);
    expect(batchAlarmLabel(changed, original)).toBe("TK101 报警");
    expect(isCurrentAlarm({ ...same, equipment: null }, original)).toBe(false);
  });
  it("超限差额保留读数精度，零限值不画相对标尺，大幅超限不越界", () => {
    expect(alarmDeviation({ value: 72.4, limitValue: 70 })).toBe(2.4);
    expect(alarmDeviation({ value: 0.36, limitValue: 0.45 })).toBe(0.09);
    expect(markerOffset({ value: -1, limitValue: 0 })).toBeNull();
    expect(markerOffset({ value: -12, limitValue: -10 })).toBe("20%");
    expect(markerOffset({ value: 200, limitValue: 50 })).toBe("48%");
  });
});
