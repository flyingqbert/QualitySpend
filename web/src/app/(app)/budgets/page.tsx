import { Suspense } from "react";
import { BudgetsScreen } from "@/features/budgets/BudgetsScreen";
import { SkeletonList } from "@/ui";

export default function BudgetsPage() {
  // useSearchParams (view, month, category in the URL) needs a Suspense boundary for the static export.
  return (
    <Suspense fallback={<SkeletonList rows={7} label="Loading budgets" />}>
      <BudgetsScreen />
    </Suspense>
  );
}
