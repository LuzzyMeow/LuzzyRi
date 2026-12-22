import type { ComponentPropsWithRef } from "react";

// 与 Android 启动器及 docs/readme/icon.png 同源的新应用图标
export default function Logo(props: ComponentPropsWithRef<"img">) {
  return (
    <img
      src="/icon.png"
      alt="LuzzyRi"
      width={256}
      height={256}
      draggable={false}
      {...props}
    />
  );
}
