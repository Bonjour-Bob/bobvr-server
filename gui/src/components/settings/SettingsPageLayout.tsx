import classNames from 'classnames';
import { ReactNode, useEffect, useRef } from 'react';
import { useLocation } from 'react-router-dom';

export function SettingsPageLayout({
  children,
  className,
  ...props
}: {
  children: ReactNode;
} & React.HTMLAttributes<HTMLDivElement>) {
  const pageRef = useRef<HTMLDivElement | null>(null);
  const { state } = useLocation();

  // SlimeVR Mod : la recherche des réglages amène sur le réglage trouvé et le
  // fait clignoter (la page peut mettre un moment à s'afficher, on réessaie)
  useEffect(() => {
    const find = (state as { find?: string } | null)?.find?.toLowerCase();
    if (!find) return;
    let tries = 0;
    const timer = setInterval(() => {
      tries++;
      const page = pageRef.current;
      if (!page) return;
      const walker = document.createTreeWalker(page, NodeFilter.SHOW_TEXT);
      while (walker.nextNode()) {
        const element = walker.currentNode.parentElement;
        if (
          element &&
          walker.currentNode.textContent?.toLowerCase().includes(find)
        ) {
          clearInterval(timer);
          element.scrollIntoView({ block: 'center', behavior: 'smooth' });
          element.classList.add('settings-search-hit');
          setTimeout(
            () => element.classList.remove('settings-search-hit'),
            2500
          );
          return;
        }
      }
      if (tries >= 10) {
        // texte pas retrouvé : au moins la bonne section
        clearInterval(timer);
        const scrollTo = (state as { scrollTo?: string }).scrollTo;
        if (scrollTo)
          page
            .querySelector(`#${scrollTo}`)
            ?.scrollIntoView({ block: 'start', behavior: 'smooth' });
      }
    }, 200);
    return () => clearInterval(timer);
  }, [state]);

  useEffect(() => {
    const typedState: { scrollTo: string; find?: string } = state;
    if (
      !pageRef.current ||
      !typedState ||
      !typedState.scrollTo ||
      typedState.find
    ) {
      return;
    }
    const elem = pageRef.current.querySelector(
      `#${typedState.scrollTo}`
    ) as HTMLElement | null;
    if (elem) {
      elem.scrollIntoView({
        block: 'start',
        behavior: 'smooth',
      });
    }
  }, [state]);

  return (
    <div ref={pageRef} className={className} {...props}>
      {children}
    </div>
  );
}

export function SettingsPagePaneLayout({
  children,
  className,
  icon,
  ...props
}: {
  children: ReactNode;
  icon: ReactNode;
} & React.HTMLAttributes<HTMLDivElement>) {
  return (
    <div
      className={classNames(
        'bg-background-70 rounded-lg px-4 py-8 flex xs:gap-4 w-full relative scroll-mt-12 mobile:scroll-mt-20',
        className
      )}
      {...props}
    >
      <div className="flex mobile:absolute mobile:right-4">
        <div className="w-10 h-10 bg-accent-background-40 flex justify-center items-center rounded-full fill-background-10">
          {icon}
        </div>
      </div>
      <div className="flex-col w-full">{children}</div>
    </div>
  );
}
