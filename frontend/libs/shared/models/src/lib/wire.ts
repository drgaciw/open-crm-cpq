/** Narrow a generated DTO to the required keys of a populated view or valid command. */
export type Present<T, K extends keyof T> = T & { [P in K]-?: NonNullable<T[P]> };
