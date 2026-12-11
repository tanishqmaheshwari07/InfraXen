import { Link } from 'react-router-dom';
import { ArrowLeft } from 'lucide-react';
import { Button, Card, CardContent } from '@/components/ui';

export function NotFoundPage() {
  return (
    <div className="min-h-screen bg-canvas flex items-center justify-center p-6">
      <Card className="max-w-md w-full text-center">
        <CardContent className="py-10 space-y-4">
          <div className="font-mono text-xs uppercase tracking-widest text-ink-secondary">
            404 · Route Not Found
          </div>
          <h1 className="font-display text-2xl font-bold text-ink">Page not found</h1>
          <p className="text-sm text-ink-secondary">
            The requested workspace route does not exist.
          </p>
          <div className="pt-2">
            <Link to="/">
              <Button leftIcon={<ArrowLeft className="w-4 h-4" />}>Return to InfraXen</Button>
            </Link>
          </div>
        </CardContent>
      </Card>
    </div>
  );
}
