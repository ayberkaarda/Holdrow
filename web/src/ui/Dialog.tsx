'use client';

import { useEffect, useId, useRef } from 'react';
import { Button } from './Button';
import css from './Dialog.module.css';

interface Props {
  title: string;
  text: string;
  /** Changes nothing. Gets the focus, and Escape means the same. */
  stay: string;
  /** Cannot be undone. */
  go: string;
  isBusy?: boolean;
  onStay: () => void;
  onGo: () => void;
}

/** Asks before something that cannot be undone. The browser keeps the focus inside. */
export function Dialog({ title, text, stay, go, isBusy = false, onStay, onGo }: Props) {
  const dialog = useRef<HTMLDialogElement>(null);
  const id = useId();
  useEffect(() => {
    const element = dialog.current;
    const before = document.activeElement;
    element?.showModal();
    element?.querySelector<HTMLElement>('[data-stay]')?.focus();
    return () => {
      element?.close();
      // By now the dialog is gone from the page, and then the browser does not do this itself.
      if (before instanceof HTMLElement && document.activeElement === document.body) {
        before.focus();
      }
    };
  }, []);
  return (
    <dialog
      ref={dialog}
      role="alertdialog"
      className={css.dialog}
      aria-labelledby={`${id}-title`}
      aria-describedby={`${id}-text`}
      onCancel={(e) => {
        e.preventDefault();
        if (!isBusy) {
          onStay();
        }
      }}
      onClick={(e) => {
        if (e.target === e.currentTarget && !isBusy) {
          onStay();
        }
      }}
    >
      <div className={css.card}>
        <h2 id={`${id}-title`} className={css.title}>
          {title}
        </h2>
        <p id={`${id}-text`} className={css.text}>
          {text}
        </p>
        <div className={css.buttons}>
          <Button kind="quiet" data-stay onClick={onStay} disabled={isBusy}>
            {stay}
          </Button>
          <Button kind="danger" onClick={onGo} disabled={isBusy}>
            {go}
          </Button>
        </div>
      </div>
    </dialog>
  );
}
