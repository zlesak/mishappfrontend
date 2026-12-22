// TypeScript 6 (Vaadin 25.2+) also checks side-effect imports such as `import './tool.css'`. Vite resolves
// those itself, so the compiler only needs to know the module exists. This lives here and not in types.d.ts
// because the Vaadin Maven plugin owns that file.
declare module '*.css';
