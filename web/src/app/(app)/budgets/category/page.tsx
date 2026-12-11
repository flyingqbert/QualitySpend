import { Suspense } from "react";
import { CategoryMonthScreen } from "@/features/budgets/CategoryMonthScreen";
import { SkeletonList } from "@/ui";

export default function CategoryMonthPage() {
  // useSearchParams (month, category, the open purchase) needs a Suspense boundary for the static export.
  return (
    <Suspense fallback={<SkeletonList rows={6} label="Loading purchases" />}>
      <CategoryMonthScreen />
    </Suspense>
  );
}
