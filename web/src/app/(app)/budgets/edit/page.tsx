import { Suspense } from "react";
import { BudgetEditScreen } from "@/features/budgets/BudgetEditScreen";
import { SkeletonList } from "@/ui";

export default function BudgetEditPage() {
  // useSearchParams (the month) needs a Suspense boundary for the static export.
  return (
    <Suspense fallback={<SkeletonList rows={7} label="Loading categories" />}>
      <BudgetEditScreen />
    </Suspense>
  );
}
