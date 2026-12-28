
import Image, { type ImageProps } from "next/image";

type DevPilotIconProps = Omit<
  ImageProps,
  "src" | "alt" | "width" | "height"
>;

export function DevPilotIcon({
  className,
  ...props
}: DevPilotIconProps) {
  return (
    <Image
      src="/devpilot-logo.webp"
      alt="DevPilot"
      width={64}
      height={64}
      className={className}
      {...props}
    />
  );
}

export function DevPilotLogo({
  className,
  ...props
}: DevPilotIconProps) {
  return (
    <div className={`flex items-center gap-2 ${className ?? ""}`}>
      <DevPilotIcon className="size-10" />
      <span className="font-heading text-xl font-semibold">
        DevPilot
      </span>
    </div>
  );
}
