/** True in the mock builds (vite --mode mock or mock-post): demo data in the browser plus the designed, not yet built, screens. */
export const MOCK = import.meta.env.MODE === 'mock' || import.meta.env.MODE === 'mock-post';

/** True only in the MVP app mock (vite --mode mock): the real screens on ShopFlark Dynatrace, with prompts, connections and AI answers faked under `src/design`. */
export const DESIGN = import.meta.env.MODE === 'mock';

/** True only in the post-MVP mock (vite --mode mock-post): the next-level screens on demo data. No backend exists for them yet. */
export const POST_MVP = import.meta.env.MODE === 'mock-post';
