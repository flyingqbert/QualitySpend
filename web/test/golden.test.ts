/**
 * Golden parity (PLAN §8): the TypeScript ports say exactly what `:shared` says. The JSON is exported from `:shared`
 * (`pnpm golden` = `./gradlew :shared:exportWebGolden`); `:shared:jvmTest` fails when it's stale.
 */
import { describe, expect, it } from "vitest";
import { fromCode, OFFLINE } from "@/api/errors";
import {
  ago,
  count,
  dateRange,
  dayHeader,
  daysLeftText,
  deviceSubtitle,
  formatMoney,
  formatMoneyShort,
  monthShort,
  monthTitle,
  moneyPlain,
  parseMoney,
  shortDate,
  weekdayDate,
} from "@/display";
import display from "./golden/display.json";
import errors from "./golden/errors.json";

describe("money", () => {
  it.each(display.money)("$cents", (c) => {
    expect(formatMoney(c.cents)).toBe(c.format);
    expect(formatMoneyShort(c.cents)).toBe(c.formatShort);
    expect(moneyPlain(c.cents)).toBe(c.plain);
  });

  it.each(display.moneyParse)("parses '$text'", (c) => {
    expect(parseMoney(c.text)).toBe(c.cents);
  });
});

describe("dates", () => {
  it.each(display.months)("$month", (c) => {
    expect(monthTitle(c.month)).toBe(c.title);
    expect(monthShort(c.month)).toBe(c.short);
  });
  it.each(display.dates)("$date", (c) => {
    expect(shortDate(c.date)).toBe(c.shortDate);
    expect(weekdayDate(c.date)).toBe(c.weekdayDate);
  });
  it.each(display.dateRanges)("$from – $to", (c) => expect(dateRange(c.from, c.to)).toBe(c.text));
  it.each(display.dayHeaders)("day header $date", (c) => expect(dayHeader(c.date, c.today)).toBe(c.text));
  it.each(display.daysLeft)("$left days left", (c) => expect(daysLeftText(c.left)).toBe(c.text));
  it.each(display.ago)("ago $then", (c) => {
    expect(ago(c.then, c.now, "thenDate" in c ? (c.thenDate as string) : undefined)).toBe(c.text);
  });
  it.each(display.counts)("count $n", (c) => expect(count(c.n, c.one)).toBe(c.text));
});

describe("devices", () => {
  it.each(display.deviceSubtitles)("$device.displayName", (c) => expect(deviceSubtitle(c.device, c.now)).toBe(c.text));
});

describe("AppError words", () => {
  it("offline", () => {
    expect(OFFLINE).toEqual(errors.offline);
  });
  it.each(errors.cases)("$status $code", (c) => {
    const e = fromCode(c.status, c.code, c.message, c.field);
    expect(e.kind).toBe(c.expected.kind);
    expect(e.readMessage).toBe(c.expected.readMessage);
    expect(e.message).toBe(c.expected.message);
    if ("field" in c.expected) expect(e.field).toBe(c.expected.field);
    if ("code" in c.expected) expect(e.code).toBe(c.expected.code);
  });
});
