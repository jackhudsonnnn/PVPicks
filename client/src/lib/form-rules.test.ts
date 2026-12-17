import { describe, expect, it } from "vitest";
import { testFormRules as rules } from "@/test/form-rules";
import { filledOptions, optionsProblem, textProblem } from "./form-rules";

describe("textProblem", () => {
  it("counts characters after trimming, as the server does", () => {
    expect(textProblem(rules.chatMessage, "   ")).toBe("Write a message first.");
    expect(textProblem(rules.chatMessage, " hi ")).toBeNull();
    expect(textProblem(rules.chatMessage, "😀".repeat(2000))).toBeNull();
    expect(textProblem(rules.chatMessage, "a".repeat(2001))).toMatch(/2000/);
    expect(textProblem(rules.tableName, "🙂".repeat(14))).toBeNull();
    expect(textProblem(rules.tableName, "x".repeat(15))).toMatch(/14/);
  });

  it("matches the whole pattern, and skips it for an empty optional field", () => {
    expect(textProblem(rules.username, "big_dog_99")).toBeNull();
    expect(textProblem(rules.username, "jack.hudson")).toMatch(/letters/);
    expect(textProblem(rules.username, "ab")).toMatch(/3/);
    expect(textProblem(rules.feedbackLink, "")).toBeNull();
    expect(textProblem(rules.feedbackLink, "https://tenor.com/x")).toBeNull();
    expect(textProblem(rules.feedbackLink, "tenor dot com")).toMatch(/http/);
  });

  it("leaves passwords untrimmed, and stays quiet until the rules load", () => {
    expect(textProblem(rules.password, " ".repeat(12), { trim: false })).toBeNull();
    expect(textProblem(rules.password, "short", { trim: false })).toMatch(/12/);
    expect(textProblem(undefined, "")).toBeNull();
  });
});

describe("optionsProblem", () => {
  it("ignores blank rows, then checks count, each option, duplicates and reserved answers", () => {
    expect(filledOptions([" Yes ", "", "no"])).toEqual(["Yes", "no"]);
    expect(optionsProblem(rules.pollOptions, ["a", " "])).toBe("Add at least two options.");
    expect(optionsProblem(rules.pollOptions, ["1", "2", "3", "4", "5", "6", "7"])).toMatch(/6/);
    expect(optionsProblem(rules.pollOptions, ["x".repeat(81), "b"])).toMatch(/80/);
    expect(optionsProblem(rules.pollOptions, ["Yes", "yes"])).toBe(
      "Each option has to be different.",
    );
    expect(optionsProblem(rules.u2pickOptions, ["Yes", "no guess"])).toMatch(/No guess/);
    expect(optionsProblem(rules.u2pickOptions, ["🎉".repeat(40), "No"])).toBeNull();
  });
});
