import { useEffect, useState } from "react";
import { EntityCard } from "@/designsystem/components/EntityCard";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useNodeStore } from "@/store/nodeStore";
import {
  DisconnectedCard,
  FIELD_CLS,
  FieldLabel,
  PRIMARY_BTN_CLS,
  StatusBanner,
} from "./SocketGuard";

/**
 * 设置分区：用户资料（直连总插座 `/api/v1/user-profile`）。
 */
export function UserProfileSection() {
  const client = useNodeStore((s) => s.client);
  const [name, setName] = useState("");
  const [persona, setPersona] = useState("");
  const [saving, setSaving] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    if (!client) return;
    let cancelled = false;
    client
      .getUserProfile()
      .then((p) => {
        if (cancelled) return;
        setName(p.name || "");
        setPersona(p.persona || "");
      })
      .catch((e) => !cancelled && setError(String(e)));
    return () => {
      cancelled = true;
    };
  }, [client]);

  if (!client) return <DisconnectedCard />;

  async function handleSave() {
    if (!client) return;
    setSaving(true);
    setError(null);
    setNotice(null);
    try {
      const updated = await client.updateUserProfile({
        name: name.trim(),
        persona: persona.trim(),
      });
      setName(updated.name);
      setPersona(updated.persona);
      setNotice("已保存用户资料");
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setSaving(false);
    }
  }

  return (
    <div className="flex flex-col gap-4">
      <StatusBanner error={error} notice={notice} />
      <EntityCard className="flex flex-col gap-3.5">
        <div className="flex items-center gap-2.5">
          <AppIcons.User className="h-4 w-4 text-[var(--mio-accent)]" />
          <span className="text-[13.5px] font-semibold text-[var(--mio-text)]">用户资料</span>
        </div>

        <FieldLabel label="昵称">
          <input
            value={name}
            onChange={(e) => setName(e.target.value)}
            placeholder="Mio 用户"
            className={FIELD_CLS}
          />
        </FieldLabel>

        <FieldLabel label="个人设定（供记忆与提示词引用）">
          <textarea
            rows={4}
            value={persona}
            onChange={(e) => setPersona(e.target.value)}
            placeholder="可选填写职业、偏好或常用语境"
            className={`${FIELD_CLS} resize-y`}
          />
        </FieldLabel>

        <div className="flex justify-end">
          <button type="button" disabled={saving} onClick={() => void handleSave()} className={PRIMARY_BTN_CLS}>
            <span>{saving ? "保存中…" : "保存"}</span>
          </button>
        </div>
      </EntityCard>
    </div>
  );
}
