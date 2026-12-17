import { createQueryClient } from "./lib/query-client";
import { createRouter } from "@tanstack/react-router";
import { routeTree } from "./routeTree.gen";
import { untilRendered, viewTransition } from "./app/page-transitions";

export const getRouter = () => {
  const queryClient = createQueryClient();

  const router = createRouter({
    routeTree,
    context: { queryClient },
    scrollRestoration: true,
    defaultPreloadStaleTime: 0,
    // Page change transitions, where the browser can tell them apart by type (otherwise pages switch at once, as
    // they would for same-page changes and reduced motion).
    defaultViewTransition:
      typeof window !== "undefined" &&
      window.CSS?.supports?.("selector(:active-view-transition-type(a))")
        ? viewTransition
        : false,
  });

  // The router's update step ends once its own state has changed, but the app renders the page from that state a
  // moment later, so the browser would capture the old page as the new one. The step waits for the new page.
  const start = router.startViewTransition;
  router.startViewTransition = (fn) =>
    start(async () => {
      await fn();
      await untilRendered(router.latestLocation.pathname);
    });

  return router;
};
