"use client";

import { EmptyState, type IconName } from "@/ui";
import { PageHeader } from "./AppShell";

/** P0 placeholder for a section the web doesn't have yet (PLAN §10 phases P1–P5). */
export function ComingSoon({ title, icon }: { title: string; icon: IconName }) {
  return (
    <>
      <PageHeader title={title} />
      <EmptyState icon={icon} title="Not on the web yet" body={`${title} is coming to the web in a later release. Use the Android app for now.`} />
    </>
  );
}
