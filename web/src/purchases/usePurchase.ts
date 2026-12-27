import { useState } from 'react';
import type { Purchase } from '@/api/types';
import { api } from '@/lib/api';
import { useLooking } from '@/lib/hooks';
import { isPassing, pause, type Problem } from '@/lib/problem';
import { isUnderWay, nextLook } from '@/lib/purchase';

/** Follows a purchase until its state is final. */
export function usePurchase(start: Purchase | null, onSignedOut: () => void) {
  const [purchase, setPurchase] = useState(start);
  const [looks, setLooks] = useState(0);
  const [problem, setProblem] = useState<Problem | null>(null);

  const look = async () => {
    if (!purchase) {
      return null;
    }
    const result = await api.purchase(purchase.id);
    setLooks((n) => n + 1);
    if (!result.ok) {
      if (result.problem.code === 'unauthenticated') {
        onSignedOut();
        return null;
      }
      setProblem(result.problem);
      return isPassing(result.problem) ? pause(result.problem, 3) : null;
    }
    setProblem(null);
    setPurchase(result.data);
    return isUnderWay(result.data) ? nextLook(looks) : null;
  };
  useLooking(look, purchase !== null && isUnderWay(purchase), nextLook(0));

  const follow = (next: Purchase) => {
    setLooks(0);
    setPurchase(next);
  };
  return { purchase, follow, problem };
}
