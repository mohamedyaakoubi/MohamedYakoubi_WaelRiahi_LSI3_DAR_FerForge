// "" means the same origin as the page: the gateway serves the built page itself in local tests.
export const GATEWAY: string = import.meta.env.VITE_GATEWAY_URL ?? "";
