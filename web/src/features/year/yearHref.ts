/** Year in review on [year]; [from] is the month Overview was on (left out when it's this month), for the way back. */
export const yearHref = (year: number, from: string, thisMonth: string): string => `/year/?year=${year}${from === thisMonth ? "" : `&month=${from}`}`;
